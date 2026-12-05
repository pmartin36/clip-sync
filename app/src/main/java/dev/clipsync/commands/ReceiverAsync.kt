package dev.clipsync.commands

import android.content.BroadcastReceiver
import android.util.Log
import dev.clipsync.ClipSyncApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object ReceiverAsync {
    fun launch(receiver: BroadcastReceiver, block: suspend () -> Unit) {
        val pending: BroadcastReceiver.PendingResult? = receiver.goAsync()
        ClipSyncApp.appScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "receiver work threw", e)
            } finally {
                pending?.finish()
            }
        }
    }

    private const val TAG = "ClipSyncCommands"
}
