// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.layout

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

private fun settingsRow(label: String, key: String) = SwitchedFeature(
    label = "Hide $label in settings",
    description = "Hides the $label row in settings.",
    feature = "layout/Menus;->$key",
    applies = Applies.AT_ONCE,
    default = false
)

private fun messageAction(label: String, key: String) = SwitchedFeature(
    label = "Hide $label in message menus",
    description = "Hides $label in the menu of a message.",
    feature = "layout/Menus;->$key",
    applies = Applies.AT_ONCE,
    default = false
)

private fun uploadItem(label: String, key: String) = SwitchedFeature(
    label = "Hide $label in upload menus",
    description = "Hides $label in the upload menus of the message box.",
    feature = "layout/Menus;->$key",
    applies = Applies.AT_ONCE,
    default = false
)

val hideMenuItemsPatch = phoenixFeaturePatch(
    name = "Hide menu items",
    description = "Adds switches in the Bliola menu to hide rows in settings, actions in message menus, items in " +
            "upload menus, and the activity cards of the theme preview.",
    group = "Menus",
    features = listOf(
        settingsRow("Family Center", "hideFamilyCenterRow"),
        settingsRow("Clips", "hideClipsRow"),
        settingsRow("Scan QR Code", "hideScanQrCodeRow"),
        settingsRow("Support", "hideSupportRow"),
        settingsRow("Acknowledgements", "hideAcknowledgementsRow"),
        settingsRow("What's New", "hideWhatsNewRow"),
        SwitchedFeature(
            label = "Hide theme activity previews",
            description = "Hides the activity cards in the theme preview of Appearance settings.",
            feature = "layout/Menus;->hideThemeActivityPreviews",
            applies = Applies.AT_ONCE
        ),
        messageAction("Bookmark", "hideBookmarkAction"),
        messageAction("Create Reminder", "hideReminderAction"),
        messageAction("Create Thread", "hideCreateThreadAction"),
        messageAction("Forward", "hideForwardAction"),
        messageAction("Apps", "hideAppsAction"),
        messageAction("Mark Unread", "hideMarkUnreadAction"),
        messageAction("Copy Message Link", "hideCopyLinkAction"),
        messageAction("Mention", "hideMentionAction"),
        uploadItem("Poll", "hidePollUpload"),
        uploadItem("Thread", "hideThreadUpload"),
        uploadItem("Apps", "hideAppsUpload")
    )
)
