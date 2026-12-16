// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("EditAttachments")

package app.bliola.extension.discord.media

import app.bliola.extension.discord.layout.ROW
import app.bliola.extension.discord.layout.icon
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.foregroundActivity
import app.bliola.extension.discord.settings.postMain
import app.bliola.extension.discord.settings.themeOf
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.ViewMatch
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.color
import app.reseam.discord.phoenix.ui.copy
import app.reseam.discord.phoenix.ui.on
import app.reseam.discord.phoenix.ui.role
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.tint
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view

internal const val ADD_ATTACHMENTS_ID = "bliola.message.add_attachments"
internal const val REPLACE_ATTACHMENT_ID = "bliola.attachment.replace"
internal const val REMOVE_ATTACHMENT_ID = "bliola.attachment.remove"

private const val DANGER_COLOR = 0xFFFA777CL

private val MESSAGE_ACTIONS = view { accessibilityId("message.actions.root") }
private val EDIT_MESSAGE_ROW = view { accessibilityId("message.actions.edit"); within(MESSAGE_ACTIONS) }
private val DELETE_MESSAGE_ROW = view { accessibilityId("message.actions.delete"); within(MESSAGE_ACTIONS) }
private val SEPARATOR = view { has(View::role, null) }
private val PENCIL_ICON = icon("ic_mana_pencil")
private val TRASH_ICON = icon("ic_mana_trash")

// In `message.actions.root`, only Edit Message (`message.actions.edit`) and Modify Attachment (no accessibilityId)
// use `ic_mana_pencil`. Matching by icon + null accessibilityId stays independent of Discord's locale.
private val MODIFY_ATTACHMENT_ROW = view {
    matching(ROW)
    has(View::accessibilityId, null)
    within(MESSAGE_ACTIONS)
    contains(PENCIL_ICON)
}

// Discord's native Remove Attachment row shares the attachment group with Modify Attachment and uses `ic_mana_trash`
// with no accessibilityId (unlike Delete Message, which has `message.actions.delete`).
private val NATIVE_REMOVE_ATTACHMENT_ROW = view {
    matching(ROW)
    has(View::accessibilityId, null)
    contains(TRASH_ICON)
}

private val EDIT_MESSAGE_GROUP = view {
    child(EDIT_MESSAGE_ROW)
}

private val MODIFY_ATTACHMENT_GROUP = view {
    child(MODIFY_ATTACHMENT_ROW)
}

private val ATTACHMENT_GROUP_WITHOUT_REMOVE = view {
    child(MODIFY_ATTACHMENT_ROW)
    lacks(NATIVE_REMOVE_ATTACHMENT_ROW)
}

private val editor = AttachmentEditor(
    backend = PhoenixAttachmentBackend,
    currentUserId = { AttachmentTracker.currentUserId },
    feedback = UploadNotifier
)

/** Adds an "Add Attachments" row to the long-press menu on your own editable messages. */
fun addAttachments(switch: Switch) {
    ensureTracking()
    Phoenix.gated({ switch.enabled && canAddAttachmentsToTarget() }) {
        appendSeparatorIfPresent(EDIT_MESSAGE_GROUP, "bliola.message.add_attachments.sep")
        Views.append(EDIT_MESSAGE_GROUP) { group ->
            val row = group.find(EDIT_MESSAGE_ROW)!!
            copy(row) {
                edit(row) {
                    accessibilityId = ADD_ATTACHMENTS_ID
                    accessibilityLabel = "Add Attachments"
                }
                edit(view { kind("text") }) { text = "Add Attachments" }
                edit(view { }) { if (accessibilityLabel != null) accessibilityLabel = "Add Attachments" }
                edit(PENCIL_ICON) { uri = "res://ic_mana_image_plus" }
            }
        }
        Views.on(view { accessibilityId(ADD_ATTACHMENTS_ID) }, "press") { button, _ ->
            val target = AttachmentTracker.resolve()
            val theme = themeOf(button)
            dismissSheet(button)
            if (target == null) {
                UploadNotifier.onError("Couldn't identify this message, try again.")
                return@on false
            }
            if (target.message?.canEditAttachments(AttachmentTracker.currentUserId) == false) {
                UploadNotifier.onError("You can't add attachments to this message.")
                return@on false
            }
            val knownCount = target.message?.attachmentCount ?: 0
            if (knownCount >= MAX_ATTACHMENTS) {
                UploadNotifier.onError("A message holds at most $MAX_ATTACHMENTS attachments.")
                return@on false
            }
            postMain {
                val activity = foregroundActivity()
                if (activity != null) {
                    showPickerKindChooser(activity, theme, title = "Add attachments") { kind ->
                        editor.addAttachments(target.channelId, target.messageId, knownCount, kind)
                    }
                } else {
                    editor.addAttachments(target.channelId, target.messageId, knownCount, PickerKind.MEDIA)
                }
            }
            false
        }
    }
}

/** Adds a "Replace Attachment" row alongside "Modify Attachment" when long-pressing your own attachments. */
fun replaceAttachment(switch: Switch) {
    ensureTracking()
    Phoenix.gated({ switch.enabled && canEditCurrentTarget() }) {
        appendSeparatorIfPresent(MODIFY_ATTACHMENT_GROUP, "bliola.attachment.replace.sep")
        Views.append(MODIFY_ATTACHMENT_GROUP) { group ->
            val row = group.find(MODIFY_ATTACHMENT_ROW)!!
            copy(row) {
                edit(row) {
                    accessibilityId = REPLACE_ATTACHMENT_ID
                    accessibilityLabel = "Replace Attachment"
                }
                edit(view { kind("text") }) { text = "Replace Attachment" }
                edit(view { }) { if (accessibilityLabel != null) accessibilityLabel = "Replace Attachment" }
                edit(PENCIL_ICON) { uri = "res://ic_mana_arrows_left_right" }
            }
        }
        Views.on(view { accessibilityId(REPLACE_ATTACHMENT_ID) }, "press") { button, _ ->
            val target = AttachmentTracker.resolve()
            val theme = themeOf(button)
            dismissSheet(button)
            val attachmentId = resolveAttachmentId(target)
            if (target == null || attachmentId == null) {
                UploadNotifier.onError("Couldn't identify this attachment, try again.")
                return@on false
            }
            val attachment = target.message?.attachments?.firstOrNull { it.id == attachmentId }
            if (attachment != null && !attachment.isMedia) {
                postMain {
                    val activity = foregroundActivity()
                    if (activity != null) {
                        showPickerKindChooser(activity, theme, title = "Replace attachment") { kind ->
                            editor.replaceAttachment(target.channelId, target.messageId, attachmentId, kind)
                        }
                    } else {
                        editor.replaceAttachment(target.channelId, target.messageId, attachmentId, PickerKind.FILES)
                    }
                }
            } else {
                editor.replaceAttachment(target.channelId, target.messageId, attachmentId, PickerKind.MEDIA)
            }
            false
        }
    }
}

/**
 * Adds a "Remove Attachment" row when Discord hides it (single-attachment message with no text).
 * Asks before deleting the message because Discord forbids leaving a message empty.
 */
fun removeLastAttachment(switch: Switch) {
    ensureTracking()
    Phoenix.gated({ switch.enabled && canEditCurrentTarget() }) {
        appendSeparatorIfPresent(ATTACHMENT_GROUP_WITHOUT_REMOVE, "bliola.attachment.remove.sep")
        Views.append(ATTACHMENT_GROUP_WITHOUT_REMOVE) { group ->
            val row = group.find(MODIFY_ATTACHMENT_ROW)!!
            val dangerColor = destructiveColor(row)
            copy(row) {
                edit(row) {
                    accessibilityId = REMOVE_ATTACHMENT_ID
                    accessibilityLabel = "Remove Attachment"
                }
                edit(view { kind("text") }) {
                    text = "Remove Attachment"
                    color = dangerColor
                }
                edit(view { }) { if (accessibilityLabel != null) accessibilityLabel = "Remove Attachment" }
                edit(PENCIL_ICON) {
                    uri = "res://ic_mana_trash"
                    tint = dangerColor
                }
            }
        }
        Views.on(view { accessibilityId(REMOVE_ATTACHMENT_ID) }, "press") { button, _ ->
            val target = AttachmentTracker.resolve()
            val theme = themeOf(button)
            dismissSheet(button)
            val attachmentId = resolveAttachmentId(target)
            if (target == null || attachmentId == null) {
                UploadNotifier.onError("Couldn't identify this attachment, try again.")
                return@on false
            }
            val filename = target.message?.attachments?.firstOrNull { it.id == attachmentId }?.filename
            postMain {
                val activity = foregroundActivity()
                if (activity != null) {
                    showDeleteMessageConfirmation(activity, theme, filename = filename) {
                        editor.removeAttachment(target.channelId, target.messageId, attachmentId)
                    }
                } else {
                    UploadNotifier.onError("Couldn't open confirmation dialog, try again.")
                }
            }
            false
        }
    }
}

private fun ensureTracking() {
    AttachmentTracker.ensureInstalled()
    PhoenixAttachmentBackend.ensureInstalled()
}

private fun canEditCurrentTarget(): Boolean {
    val target = AttachmentTracker.resolve() ?: return false
    val message = target.message ?: return true
    return message.canEditAttachments(AttachmentTracker.currentUserId)
}

private fun canAddAttachmentsToTarget(): Boolean {
    val target = AttachmentTracker.resolve() ?: return false
    val message = target.message ?: return true
    return message.canEditAttachments(AttachmentTracker.currentUserId) && message.attachmentCount < MAX_ATTACHMENTS
}

internal fun resolveAttachmentId(target: ResolvedTarget?): String? {
    if (target == null) return null
    if (target.attachmentId != null) return target.attachmentId
    // If the message has only one attachment, the target is unambiguous even if longPress didn't expose its URL.
    val attachments = target.message?.attachments.orEmpty()
    return attachments.singleOrNull()?.id
}

private fun appendSeparatorIfPresent(groupMatch: ViewMatch, id: String) {
    val groupWithSeparator = view {
        matching(groupMatch)
        child(SEPARATOR)
    }
    Views.append(groupWithSeparator) { group ->
        val sep = group.children.first { it.role == null }
        copy(sep) {
            edit(sep) { accessibilityId = id }
        }
    }
}

private fun destructiveColor(row: View): Long {
    val sheet = row.ancestors.firstOrNull { it.accessibilityId == "message.actions.root" }
    val deleteRow = sheet?.find(DELETE_MESSAGE_ROW)
    return deleteRow?.find(view { kind("text") })?.color ?: DANGER_COLOR
}

internal fun dismissSheet(view: View) {
    val sheet = view.ancestors.firstOrNull { "dismiss" in it.on.orEmpty() }
        ?: view.ancestors.firstOrNull { it.kind == "sheet" }
        ?: return
    Views.send(sheet, "dismiss")
}
