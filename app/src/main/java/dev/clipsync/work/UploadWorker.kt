package dev.clipsync.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dev.clipsync.app.AppGraph
import dev.clipsync.app.AppGraphs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val g = AppGraphs.get(applicationContext)
        val gate = FollowUpGate.open()
        try {
            g.reconcile()
            val result = withContext(NonCancellable) { g.engineRunner.run(g.network) { isStopped } }
                ?: return Result.retry()
            if (isStopped) return Result.retry()
            val streak = g.status.retryStreak()
            val decision = WorkDecision.after(
                result,
                modeOn = g.sessionDao.active() != null,
                now = g.clock.now(),
                noRouteSince = g.status.noRouteSince(),
                lastSessionEndedAt = g.sessionDao.all().mapNotNull { it.endedAt }.maxOrNull(),
                retryStreak = streak,
                maxQueuedAttempts = g.taggedItemDao.queuedOldestFirst().maxOfOrNull { it.attempts } ?: 1,
            )
            if (decision.action == Decision.Action.RETRY) return Result.retry()
            if (decision.incrementStreak) g.status.setRetryStreak(streak + 1)
            AndroidUploadScheduler.LOCK.withLock {
                val requested = FollowUpGate.closeAndConsume(gate)
                when {
                    requested -> enqueueFollowUp(g, 0, ExistingWorkPolicy.APPEND_OR_REPLACE)
                    decision.action == Decision.Action.FOLLOW_UP -> enqueueFollowUp(g, decision.delaySeconds, ExistingWorkPolicy.APPEND_OR_REPLACE)
                    decision.action == Decision.Action.GIVE_UP -> g.status.markGaveUp()
                    else -> Unit
                }
            }
            return Result.success()
        } finally {
            withContext(NonCancellable) { handOver(g, gate) }
        }
    }

    /** A request that arrived during a run that ends without its final step becomes one immediate follow-up, unless this work was cancelled. */
    private suspend fun handOver(g: AppGraph, gate: FollowUpGate.Token) = AndroidUploadScheduler.LOCK.withLock {
        if (FollowUpGate.closeAndConsume(gate) && UploadWork.isUnfinished(WorkManager.getInstance(applicationContext), id)) {
            enqueueFollowUp(g, 0, ExistingWorkPolicy.REPLACE)
        }
    }

    private suspend fun enqueueFollowUp(g: AppGraph, delaySeconds: Long, policy: ExistingWorkPolicy) {
        UploadWork.enqueue(
            WorkManager.getInstance(applicationContext),
            UploadWork.request(UploadWorker::class.java, g.settings.current(), delaySeconds),
            policy,
        ).await()
    }
}
