// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class EventFramesTest {
    private val event = byteArrayOf(3, 10)
    private val otherEvent = byteArrayOf(3, 11, 12)
    private val viewInput = byteArrayOf(0, 0, 0, 0, 1, 1)

    private fun batch(vararg elements: ByteArray) =
        byteArrayOf(4) + ByteArray(15) + elements.flatMap { byteArrayOf(it.size.toByte(), 0, 0, 0).asList() + it.asList() }

    @Test
    fun `edits the events of a batch in place`() {
        val edited = editEvents(batch(event, viewInput, otherEvent)) { if (it contentEquals event) byteArrayOf(3, 20, 21, 22) else it }

        assertContentEquals(batch(byteArrayOf(3, 20, 21, 22), viewInput, otherEvent), edited)
    }

    @Test
    fun `drops an event and keeps the rest of its batch`() =
        assertContentEquals(batch(viewInput, otherEvent), editEvents(batch(event, viewInput, otherEvent)) { it.takeUnless { it contentEquals event } })

    @Test
    fun `leaves nothing of a batch whose events are all dropped`() = assertNull(editEvents(batch(event, otherEvent)) { null })

    @Test
    fun `edits an event outside a batch`() = assertNull(editEvents(event) { null })

    // Discord dispatches an empty frame to run Phoenix again after a failed turn.
    @Test
    fun `passes on frames without events`() {
        assertContentEquals(byteArrayOf(), editEvents(byteArrayOf()) { null })
        assertContentEquals(viewInput, editEvents(viewInput) { null })
    }
}
