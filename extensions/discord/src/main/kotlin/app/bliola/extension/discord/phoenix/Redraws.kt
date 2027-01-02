// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.ui.Component
import app.reseam.discord.phoenix.ui.Views
import java.util.concurrent.ConcurrentHashMap

/** Draws the views of some components again, where [Views.refresh] draws every view again. */
internal object Redraws {
    private val waiting = ConcurrentHashMap.newKeySet<Component>()

    @Volatile
    private var render: (() -> ByteArray?) -> Unit = {}

    fun connect(render: (() -> ByteArray?) -> Unit) {
        this.render = render
    }

    fun request(components: Collection<Component>) {
        waiting += components
        render(::batch)
    }

    private fun batch(): ByteArray? {
        val components = waiting.toList().onEach(waiting::remove)
        // An update runs the rules on a copy too, and would mark what a feature put there, such as a translation.
        val views = components.flatMap { Views.all(it.match) }.filterNot { it.copied }.map { it.id }
        return if (views.isEmpty()) null else OwnViewOps.touch(views)
    }
}
