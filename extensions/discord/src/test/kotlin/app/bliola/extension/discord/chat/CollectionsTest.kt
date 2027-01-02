// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectionsTest {
    // Discord's share page has a guest of its own, whose events reach the features on another thread than the chats'.
    @Test
    fun `keeps to its size while two threads read and write it`() {
        val map = latest<Int, Int>(100)
        val threads = Executors.newFixedThreadPool(2) { task -> Thread(task).apply { isDaemon = true } }
        val done = threads.invokeAll(List(2) { seed -> Callable { repeat(200_000) { map[(it * 7 + seed) % 300] = it; map[it % 300] } } }, 20, TimeUnit.SECONDS)
        done.forEach { it.get() }
        assertEquals(100, map.size)
        assertEquals(100, map.keys.toList().size)
        threads.shutdown()
    }
}
