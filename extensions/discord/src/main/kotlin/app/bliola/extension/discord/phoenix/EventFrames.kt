// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val EVENT: Byte = 3
private const val BATCH: Byte = 4
private const val HEADER_SIZE = 16

/**
 * Runs [edit] on each host event in a [frame] Discord dispatches to Phoenix, where null drops the event.
 * Returns null when nothing is left to dispatch.
 *
 * A frame is empty, one event, one view input, or a batch: a header, then events and view inputs, each
 * after its size.
 */
internal fun editEvents(frame: ByteArray, edit: (ByteArray) -> ByteArray?): ByteArray? = when (frame.firstOrNull()) {
    EVENT -> edit(frame)
    BATCH -> {
        val elements = elements(frame)
        val kept = elements.mapNotNull { if (it.firstOrNull() == EVENT) edit(it) else it }
        when {
            kept.isEmpty() -> null
            kept.size == elements.size && kept.indices.all { kept[it] === elements[it] } -> frame
            else -> batch(frame.copyOf(HEADER_SIZE), kept)
        }
    }
    else -> frame
}

private fun elements(batch: ByteArray): List<ByteArray> = buildList {
    val buffer = ByteBuffer.wrap(batch).order(ByteOrder.LITTLE_ENDIAN).apply { position(HEADER_SIZE) }
    while (buffer.hasRemaining()) add(ByteArray(buffer.getInt()).also(buffer::get))
}

private fun batch(header: ByteArray, elements: List<ByteArray>): ByteArray {
    val buffer = ByteBuffer.allocate(HEADER_SIZE + elements.sumOf { Int.SIZE_BYTES + it.size }).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put(header)
    elements.forEach { buffer.putInt(it.size).put(it) }
    return buffer.array()
}
