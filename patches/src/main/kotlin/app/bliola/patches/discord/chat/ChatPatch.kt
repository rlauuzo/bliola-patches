// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.chat

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

val tweakChatPatch = phoenixFeaturePatch(
    name = "Tweak chat",
    description = "Adds switches in the Bliola menu to copy profile text, delete messages and open masked links " +
            "without asking, hide or show blocked messages, show seconds and full search dates, reveal " +
            "spoilers, jump without scrolling or to the first message, preview drafts, color mentions by role, " +
            "mark server staff, turn off message swipes and reply to or delete your messages with taps.",
    group = "Chat",
    features = listOf(
        SwitchedFeature(
            label = "Colored names",
            description = "Colors mentions with the member's role color.",
            feature = "chat/ColoredNames;->coloredNames",
            default = false,
            applies = Applies.AFTER_RESTART
        ),
        SwitchedFeature(
            label = "Copy profile text",
            description = "Lets you select and copy the bio and custom status on profiles.",
            feature = "chat/Chat;->copyProfileText",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Delete without confirmation",
            description = "Deletes your messages from the long-press menu without asking.",
            feature = "chat/Chat;->deleteWithoutConfirmation",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Disable message swipes",
            description = "Stops swipes on messages from starting replies or edits.",
            feature = "chat/Chat;->disableMessageSwipes",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Draft preview",
            description = "Shows how your message will look before you send it, with a preview Discord is still testing.",
            feature = "chat/Chat;->draftPreview",
            default = false,
            applies = Applies.AFTER_RESTART
        ),
        SwitchedFeature(
            label = "Full search dates",
            description = "Shows the date and time of each search result.",
            feature = "chat/Chat;->fullSearchDates",
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Hide blocked messages",
            description = "Hides messages from blocked and ignored users.",
            feature = "chat/BlockedMessages;->hideBlockedMessages",
            default = false,
            applies = Applies.AFTER_RESTART
        ),
        SwitchedFeature(
            label = "Instant chat jumps",
            description = "Jumps to messages without scrolling there.",
            feature = "chat/Chat;->instantChatJumps",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Jump to first message",
            description = "Adds a button above Jump To Present that jumps to the first message of a chat.",
            feature = "chat/JumpToFirstMessage;->jumpToFirstMessage",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Moderator badges",
            description = "Marks the owner, admins and moderators next to their names in chat.",
            feature = "chat/ModeratorBadges;->moderatorBadges",
            default = false,
            applies = Applies.AFTER_RESTART
        ),
        SwitchedFeature(
            label = "Precise timestamps",
            description = "Shows seconds in chat timestamps.",
            feature = "chat/Chat;->preciseTimestamps",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Quick reply and delete",
            description = "Double-tap your own message to reply to it. A third tap deletes it without asking.",
            feature = "chat/QuickActions;->quickReplyAndDelete",
            default = false,
            applies = Applies.AFTER_RESTART
        ),
        SwitchedFeature(
            label = "Reveal spoilers",
            description = "Shows spoilers without a tap.",
            feature = "chat/Chat;->revealSpoilers",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Show blocked messages",
            description = "Opens collapsed messages from blocked and ignored users, unless Hide blocked messages is on.",
            feature = "chat/BlockedMessages;->showBlockedMessages",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Skip masked link warnings",
            description = "Opens masked links without the warning.",
            feature = "chat/Chat;->skipMaskedLinkWarnings",
            default = false,
            applies = Applies.AT_ONCE
        )
    )
)
