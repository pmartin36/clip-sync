package dev.clipsync.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.clipsync.app.AppGraphs
import kotlinx.coroutines.CancellationException

class MediaTriggerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val g = AppGraphs.get(applicationContext)
        try {
            if (g.reconcile() > 0) {
                g.uploadScheduler.requestUpload()
                ModeGraph.scheduler(applicationContext).onDeadlineChanged(g.autoOffDeadline())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "trigger run step threw", e)
        }
        if (!isStopped && g.sessionDao.active() != null) {
            AndroidModeScheduler.enqueueTrigger(
                WorkManager.getInstance(applicationContext),
                g.settings.current().tagPhotos,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
            )
        }
        return Result.success()
    }

    private companion object {
        const val TAG = "ClipSyncMode"
    }
}
