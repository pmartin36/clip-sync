package dev.clipsync.widget

import android.content.Context
import dev.clipsync.app.PerGraph

object WidgetGraph {
    private val holder = PerGraph<WidgetRefresher> { g, c -> WidgetRefresher.glance(c, g.status.view, g.statusCopy) }
    fun refresher(context: Context): WidgetRefresher = holder.get(context)
    fun install(refresher: WidgetRefresher) = holder.install(refresher)
    fun reset() = holder.reset()
}
