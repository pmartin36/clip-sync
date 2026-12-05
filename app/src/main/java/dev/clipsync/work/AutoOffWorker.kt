package dev.clipsync.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class AutoOffWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val enforcer = ModeEnforcerRegistry.get() ?: return Result.retry()
        withContext(NonCancellable) { enforcer.enforce() }
        return Result.success()
    }
}
