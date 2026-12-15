// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.layout

import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

val hideActivityInvitesPatch = phoenixFeaturePatch(
    name = "Hide activity invites",
    description = "Hides invites to activities and games on messages.",
    feature = "layout/Layout;->hideActivityInvites",
    default = false
)

val hideGiftButtonPatch = phoenixFeaturePatch(
    name = "Hide gift button",
    description = "Hides the gift button next to the message box.",
    feature = "layout/Layout;->hideGiftButton"
)

val hideGiftCardsPatch = phoenixFeaturePatch(
    name = "Hide gift cards",
    description = "Hides the cards of gift links in chat.",
    feature = "layout/Layout;->hideGiftCards",
    default = false
)

val hideLinkCardsPatch = phoenixFeaturePatch(
    name = "Hide link cards",
    description = "Hides the previews of links in chat. Emoji and sticker links keep theirs.",
    feature = "layout/Layout;->hideLinkCards",
    default = false
)

val hideNitroButtonsPatch = phoenixFeaturePatch(
    name = "Hide Nitro buttons",
    description = "Hides the Nitro buttons in settings and on your profile.",
    feature = "layout/Layout;->hideNitroButtons"
)

val hidePhoenixSwitchesPatch = phoenixFeaturePatch(
    name = "Hide Phoenix switches",
    description = "Hides the settings that switch back to the old app, as they do nothing with Always use Phoenix.",
    feature = "layout/Layout;->hidePhoenixSwitches"
)

val hideQuestsPatch = phoenixFeaturePatch(
    name = "Hide quests",
    description = "Hides quests and their buttons in settings and on your profile.",
    feature = "layout/Layout;->hideQuests"
)

val hideReactionsPatch = phoenixFeaturePatch(
    name = "Hide reactions",
    description = "Hides the reactions on messages.",
    feature = "layout/Layout;->hideReactions",
    default = false
)

val hideReplyPreviewsPatch = phoenixFeaturePatch(
    name = "Hide reply previews",
    description = "Shows replies as plain messages, without the message they reply to.",
    feature = "layout/Layout;->hideReplyPreviews",
    default = false
)

val hideShopButtonsPatch = phoenixFeaturePatch(
    name = "Hide Shop buttons",
    description = "Hides the Shop buttons in settings and on your profile.",
    feature = "layout/Layout;->hideShopButtons"
)
