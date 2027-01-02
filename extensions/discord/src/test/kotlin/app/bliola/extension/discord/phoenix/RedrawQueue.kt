// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.ui.Views

/** Stands in for the guest's thread. Making one takes over what features ask of [Redraws]. */
internal class RedrawQueue {
    private val queue = ArrayDeque<() -> ByteArray?>()

    init {
        Redraws.connect { queue += it }
    }

    fun draw(): List<ByteArray> =
        generateSequence { queue.removeFirstOrNull() }.mapNotNull { it() }.map { Views.render(it, it.size) }.toList()
}
