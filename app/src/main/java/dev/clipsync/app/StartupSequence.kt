package dev.clipsync.app

import android.content.Context
import android.util.Log
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.notify.NotifyGraph
import dev.clipsync.notify.StatusNotification
import dev.clipsync.widget.WidgetGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class StartupSequence(
    private val createChannel: () -> Unit,
    private val ensureKey: () -> Unit,
    private val registerCommands: () -> Unit,
    private val startRefresher: () -> Unit,
    private val startWidgetRefresher: () -> Unit,
    private val reconcile: suspend () -> Unit,
    private val onAppStart: suspend () -> Unit,
) {
    /** Runs the four synchronous steps in order on the caller's thread, then launches reconcile -> onAppStart on [scope]. */
    fun run(scope: CoroutineScope): Job {
        createChannel()
        ensureKey()
        registerCommands()
        startRefresher()
        startWidgetRefresher()
        return scope.launch {
            step("reconcile") { reconcile() }
            step("onAppStart") { onAppStart() }
        }
    }

    private suspend fun step(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ClipSyncApp", "startup $name threw", e)
        }
    }

    companion object {
        fun forApp(context: Context, scope: CoroutineScope): StartupSequence {
            val app = context.applicationContext
            return StartupSequence(
                createChannel = { StatusNotification.createChannel(app) },
                ensureKey = { AppGraphs.get(app).identity.ensureKeyPair() },
                registerCommands = { CommandsGraph.commands(app) },
                startRefresher = { NotifyGraph.refresher(app).start(scope) },
                startWidgetRefresher = { WidgetGraph.refresher(app).start(scope) },
                reconcile = { AppGraphs.get(app).reconcile() },
                onAppStart = { CommandsGraph.commands(app).onAppStart() },
            )
        }
    }
}
