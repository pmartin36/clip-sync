package dev.clipsync.commands

import android.content.Context
import dev.clipsync.app.PerGraph
import dev.clipsync.work.ModeEnforcerRegistry
import dev.clipsync.work.ModeGraph

object CommandsGraph {
    private val holder = PerGraph<Commands> { g, c ->
        Commands(
            g.modeController, ModeGraph.scheduler(c), g.uploadScheduler, g.untag, g.settings, g.status,
            g.autoOffDeadline, g.sessionDao, g.taggedItemDao, g.clock,
        )
    }

    fun commands(context: Context): Commands = holder.get(context).also { ModeEnforcerRegistry.set(it) }
    fun install(commands: Commands) = holder.install(commands)
    fun reset() = holder.reset()
}
