package dev.clipsync.work

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.await
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.SessionDao
import dev.clipsync.upload.NetworkState
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.UploadScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AndroidUploadScheduler(
    context: Context,
    private val workerClass: Class<out ListenableWorker>,
    private val evaluateEligibility: suspend (NetworkState) -> Unit,
    private val settings: SettingsRepository,
    private val status: StatusRepository,
    private val network: NetworkState,
    private val sessionDao: SessionDao,
    private val scope: CoroutineScope,
) : UploadScheduler {
    private val appContext = context.applicationContext

    private fun workManager() = WorkManager.getInstance(appContext)

    override fun requestUpload() { submit(RequestKind.NEW_WORK) }
    override fun syncNow() { submit(RequestKind.MANUAL_SYNC) }
    override fun requiredNetworkChanged() { submit(RequestKind.NETWORK_CHANGED) }

    override fun stopSync() {
        scope.launch {
            LOCK.withLock {
                if (sessionDao.active() == null) workManager().cancelUniqueWork(WorkNames.UPLOAD).await()
            }
        }
    }

    private fun submit(kind: RequestKind) {
        scope.launch { LOCK.withLock { handle(kind) } }
    }

    private suspend fun handle(kind: RequestKind) {
        evaluateEligibility(network)
        if (kind == RequestKind.MANUAL_SYNC) status.resetGiveUp()
        val wm = workManager()
        when (val plan = RequestPolicy.decide(kind, UploadWork.state(wm))) {
            Plan.NoCall -> Unit
            is Plan.Enqueue -> enqueue(wm, plan.policy, plan.expedited)
            is Plan.FollowUp ->
                if (!FollowUpGate.requestWhileRunning()) enqueue(wm, plan.gateClosedPolicy, expedited = false)
        }
    }

    private suspend fun enqueue(wm: WorkManager, policy: ExistingWorkPolicy, expedited: Boolean) {
        UploadWork.enqueue(wm, UploadWork.request(workerClass, settings.current(), expedited = expedited), policy).await()
    }

    companion object {
        /** Serializes upload requests and UploadWorker's final step and hand-over (gate close, give-up, follow-up enqueue). */
        internal val LOCK = Mutex()

        fun create(
            context: Context,
            evaluateEligibility: suspend (NetworkState) -> Unit,
            settings: SettingsRepository,
            status: StatusRepository,
            network: NetworkState,
            sessionDao: SessionDao,
            scope: CoroutineScope,
        ): AndroidUploadScheduler =
            AndroidUploadScheduler(context, UploadWorker::class.java, evaluateEligibility, settings, status, network, sessionDao, scope)
    }
}
