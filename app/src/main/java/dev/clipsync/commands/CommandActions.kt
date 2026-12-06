package dev.clipsync.commands

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object CommandActions {
    const val START_MODE = "dev.clipsync.action.START_MODE"
    const val STOP_MODE = "dev.clipsync.action.STOP_MODE"
    const val SYNC = "dev.clipsync.action.SYNC"
    const val STOP_SYNC = "dev.clipsync.action.STOP_SYNC"
    const val UNTAG_LAST = "dev.clipsync.action.UNTAG_LAST"
    const val UPLOAD_NOW = "dev.clipsync.action.UPLOAD_NOW"
    val ALL: List<String> = listOf(START_MODE, STOP_MODE, SYNC, STOP_SYNC, UNTAG_LAST, UPLOAD_NOW)

    fun intent(context: Context, action: String): Intent {
        require(action in ALL) { "Unknown command action: $action" }
        return Intent(context, CommandReceiver::class.java).setAction(action)
    }

    fun pendingIntent(context: Context, action: String): PendingIntent {
        val code = ALL.indexOf(action)
        require(code >= 0) { "Unknown command action: $action" }
        return PendingIntent.getBroadcast(context, code, intent(context, action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
