// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProtobufTest {
    @Test
    fun `splits a message into fields whose bytes make the message again`() {
        // A varint field, a fixed64, a string, a fixed32, and a varint written longer than it needs to be.
        val message = bytes(0x08, 0x96, 0x01, 0x11, 1, 2, 3, 4, 5, 6, 7, 8, 0x1A, 2, 0x68, 0x69, 0x25, 1, 2, 3, 4, 0x28, 0x81, 0x00)
        val fields = protoFields(message)
        assertEquals(listOf(1, 2, 3, 4, 5), fields.map { it.number })
        assertEquals(listOf(150L, 1L), listOf(fields[0].varint, fields[4].varint))
        assertEquals("hi", fields[2].payload.decodeToString())
        assertContentEquals(message, fields.map { it.bytes }.reduce(ByteArray::plus))
    }

    @Test
    fun `reads back the varints it writes, up to the largest`() {
        for (value in listOf(0L, 127L, 128L, 0xFFFFFFFFL, Long.MAX_VALUE, -1L)) {
            assertEquals(value, protoFields(varintField(536_870_911, value)).single().varint)
        }
    }

    @Test
    fun `refuses a message it cannot read to its end`() {
        val broken = mapOf(
            "a tag without a value" to bytes(0x08),
            "a varint that never ends" to ByteArray(12) { if (it == 0) 0x08 else 0xFF.toByte() },
            "a string past the end" to bytes(0x1A, 5, 0x68),
            "a length past what an array holds" to bytes(0x1A, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0x01),
            "a fixed64 past the end" to bytes(0x11, 1, 2, 3),
            "a group" to bytes(0x0B, 0x0C),
            "a field numbered 0" to bytes(0x00, 1),
            "a field numbered 2^32 + 1, which is 1 as an Int" to bytes(0x88, 0x80, 0x80, 0x80, 0x80, 0x01, 1)
        )
        for ((name, message) in broken) assertFailsWith<IllegalArgumentException>(name) { protoFields(message) }
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
