package dev.clipsync.notify

import android.content.Context
import dev.clipsync.app.PerGraph

object NotifyGraph {
    private val holder = PerGraph<NotificationRefresher> { g, c -> NotificationRefresher(c, g.status, g.statusCopy, g.clock) }
    fun refresher(context: Context): NotificationRefresher = holder.get(context)
    fun install(refresher: NotificationRefresher) = holder.install(refresher)
    fun reset() = holder.reset()
}
