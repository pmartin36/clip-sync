package dev.clipsync.work

import android.content.Context
import dev.clipsync.app.PerGraph

object ModeGraph {
    private val holder = PerGraph<ModeScheduler> { g, c -> AndroidModeScheduler(c, g.clock) }
    fun scheduler(context: Context): ModeScheduler = holder.get(context)
    fun install(scheduler: ModeScheduler) = holder.install(scheduler)
    fun reset() = holder.reset()
}
