package dev.clipsync.debug

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.commands.ReceiverAsync
import dev.clipsync.data.db.MAX_ATTEMPTS
import dev.clipsync.widget.ClipWidgetReceiver
import kotlinx.coroutines.flow.first

class DebugStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actions = DebugConfig.parse(extrasOf(intent))
        val app = context.applicationContext
        ReceiverAsync.launch(this) { actions.forEach { run(it, app) } }
    }
}

@Suppress("DEPRECATION")
private fun extrasOf(intent: Intent): Map<String, String> {
    val bundle = intent.extras ?: return emptyMap()
    return bundle.keySet().mapNotNull { key -> bundle.get(key)?.toString()?.let { key to it } }.toMap()
}

private suspend fun run(action: DebugAction, app: Context) {
    val g = AppGraphs.get(app)
    val tag = DebugMediaDumpReceiver.TAG
    when (action) {
        is DebugAction.SetUser -> g.settings.setUsername(action.value)
        is DebugAction.SetPort -> g.settings.setPort(action.value)
        is DebugAction.SetFolder -> g.settings.setProjectsFolder(action.value)
        is DebugAction.SetAddresses -> g.settings.setAddresses(action.value)
        is DebugAction.SetProject -> g.settings.setCurrentProject(action.name)
        DebugAction.DumpKey -> {
            g.identity.ensureKeyPair()
            Log.i(tag, "PUBKEY ${g.identity.publicKeyLine()}")
        }
        is DebugAction.Mode ->
            if (action.on) CommandsGraph.commands(app).startMode() else CommandsGraph.commands(app).stopMode()
        DebugAction.Sync -> CommandsGraph.commands(app).syncNow()
        is DebugAction.Block -> g.status.setBlocked(action.reason)
        DebugAction.FailNewest ->
            g.taggedItemDao.newest()?.let { g.taggedItemDao.markFailedAttempt(it.id, MAX_ATTEMPTS, "debug") }
        DebugAction.PinWidget -> pinWidget(app, tag)
        DebugAction.ForceGiveUp -> g.status.markGaveUp()
        DebugAction.DumpStatus -> {
            val view = g.status.view.first()
            Log.i(tag, "STATUS ${g.statusCopy.statusLine(view).text}")
            Log.i(tag, "JOB ${view.snapshot.syncRunState}")
        }
    }
}

private fun pinWidget(app: Context, tag: String) {
    val mgr = AppWidgetManager.getInstance(app)
    if (!mgr.isRequestPinAppWidgetSupported) {
        Log.i(tag, "PIN_WIDGET unsupported")
        return
    }
    try {
        val ok = mgr.requestPinAppWidget(ComponentName(app, ClipWidgetReceiver::class.java), null, null)
        Log.i(tag, "PIN_WIDGET requested=$ok")
    } catch (e: IllegalStateException) {
        Log.w(tag, "PIN_WIDGET failed: ${e.message}")
    }
}
