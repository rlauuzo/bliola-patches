// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.misc.phoenix

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

/**
 * Whether a launch, push or background start runs Phoenix instead of React Native.
 */
internal object RunsPhoenixFingerprint : Fingerprint(
    definingClass = "Lcom/discord/phoenix_launch/PhoenixLaunch;",
    returnType = "Z",
    filters = listOf(
        string("launch_client"),
        string("unhealthy_phoenix_launches")
    )
)
