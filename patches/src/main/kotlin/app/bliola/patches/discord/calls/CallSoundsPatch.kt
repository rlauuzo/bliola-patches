// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.calls

import app.bliola.patches.discord.misc.phoenix.alwaysUsePhoenixPatch
import app.bliola.patches.discord.shared.Constants.COMPATIBILITY_DISCORD
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import java.io.IOException
import java.net.URL

private const val TIMEOUT_MS = 10_000

/**
 * The sounds of Discord's Play pack that Phoenix uses. The Halloween, winter and novelty sounds are left out, as only
 * the old client uses them.
 */
private val SOUNDS = mapOf(
    "user_join" to "b135ff6c8e091b43",
    "user_leave" to "7b9a183742515fc2",
    "user_moved" to "4003230e4086b680",
    "call_calling" to "5146737af413d88e",
    "stream_started" to "abe52a3c92953edb",
    "stream_ended" to "cbff07b5a83e0321",
    "stream_user_joined" to "3d2af2764581bb2e",
    "stream_user_left" to "24ae9dc0184bd570",
    "camera_on" to "855607d0932ea396",
    "camera_off" to "b1dd204729fe78b4",
    "reconnect" to "7dfc49b36dea3a6c",
    "activity_launch" to "a71f183dc4de32a3",
    "activity_end" to "878f7e7f2b3bf972",
    "activity_user_join" to "31d2551c00b7c91e",
    "activity_user_left" to "9f34f40112215f5e",
    "success" to "90241c95e51f9261",
    "message2" to "91f9f6fa8cc9ea5c",
    "message3" to "4f53c2f31ea0cdd8",
    "mention1" to "3baf62fc7aebb0a3",
    "mention2" to "e0a0235d2fa32496",
    "mention3" to "260dfacf63b6cb13",
    "stage_waiting" to "7458c5c3bc415b01",
    "vibing_wumpus" to "f4b4eb5a3dd2dbff"
)

// Phoenix looks in assets/sounds before it asks Play, so the sounds need no code in the app.
@Suppress("unused")
val callSoundsPatch = patch(
    name = "Call sounds",
    description = "Brings back the sounds for joining, leaving, streams and more, which Google Play doesn't deliver to " +
            "patched apps. Downloads 3 MB from Discord while patching."
) {
    compatibleWith(COMPATIBILITY_DISCORD)

    dependsOn(alwaysUsePhoenixPatch)

    execute {
        SOUNDS.forEach { (name, asset) ->
            val sound = try {
                download("https://discord.com/assets/$asset.mp3")
            } catch (exception: IOException) {
                throw PatchException(
                    "Could not download Discord's sounds. Check your connection, or patch without Call sounds.",
                    exception
                )
            }
            resourceFile("assets/sounds/$name.mp3", copy = false).apply { parentFile.mkdirs() }.writeBytes(sound)
        }
    }
}

internal fun download(url: String): ByteArray = URL(url).openConnection().run {
    connectTimeout = TIMEOUT_MS
    readTimeout = TIMEOUT_MS
    getInputStream().use { it.readBytes() }.also {
        // Java 21 and older return a download that was cut off as if it were whole.
        if (it.size != contentLength) throw IOException("Got ${it.size} of $contentLength bytes of $url")
    }
}
