// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.calls

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

val callsPatch = phoenixFeaturePatch(
    name = "Calls",
    description = "Adds a switch in the Bliola menu to stay in DM calls nobody joins.",
    group = "Calls",
    features = listOf(
        SwitchedFeature(
            label = "Disable call idle",
            description = "Stays in a DM call nobody joins instead of leaving it after three minutes.",
            feature = "calls/Calls;->disableCallIdle",
            applies = Applies.AT_ONCE
        )
    )
)

val allowRegionBlockedVideoPatch = phoenixFeaturePatch(
    name = "Allow region-blocked video",
    description = "Turns camera and screen share back on in regions where Discord blocks them, such as Brazil. " +
            "Using it may break Discord's terms or local law.",
    group = "Calls",
    default = false,
    features = listOf(
        SwitchedFeature(
            label = "Allow region-blocked video",
            description = "Turns camera and screen share back on in regions where Discord blocks them.",
            feature = "calls/Calls;->allowRegionBlockedVideo",
            applies = Applies.AFTER_RESTART
        )
    )
)
