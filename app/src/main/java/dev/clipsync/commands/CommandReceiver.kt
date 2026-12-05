package dev.clipsync.commands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val op = operation(intent.action) ?: return
        val app = context.applicationContext
        ReceiverAsync.launch(this) { op(CommandsGraph.commands(app)) }
    }

    companion object {
        internal fun operation(action: String?): (suspend (Commands) -> Unit)? = when (action) {
            CommandActions.START_MODE -> { c -> c.startMode() }
            CommandActions.STOP_MODE -> { c -> c.stopMode() }
            CommandActions.SYNC -> { c -> c.syncNow() }
            CommandActions.STOP_SYNC -> { c -> c.stopSync() }
            CommandActions.UNTAG_LAST -> { c -> c.untagLast() }
            CommandActions.UPLOAD_NOW -> { c -> c.uploadNow() }
            else -> null
        }
    }
}
