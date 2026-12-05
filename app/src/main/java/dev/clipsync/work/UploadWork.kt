package dev.clipsync.work

import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.clipsync.data.Settings
import dev.clipsync.status.SyncRunState
import dev.clipsync.upload.UploadPolicy
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

typealias UploadJobState = SyncRunState

object UploadWork {
    const val BACKOFF_SECONDS = 30L

    fun request(
        worker: Class<out ListenableWorker>,
        settings: Settings,
        delaySeconds: Long = 0,
        expedited: Boolean = false,
    ): OneTimeWorkRequest {
        require(delaySeconds >= 0) { "delaySeconds must not be negative" }
        require(!(expedited && delaySeconds > 0)) { "Expedited jobs cannot be delayed" }
        return OneTimeWorkRequest.Builder(worker)
            .setConstraints(NetworkConstraint.of(UploadPolicy.requiredNetwork(settings)))
            .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(WorkNames.UPLOAD)
            .apply { if (delaySeconds > 0) setInitialDelay(delaySeconds, TimeUnit.SECONDS) }
            .apply { if (expedited) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
    }

    fun enqueue(workManager: WorkManager, request: OneTimeWorkRequest, policy: ExistingWorkPolicy): Operation =
        workManager.enqueueUniqueWork(WorkNames.UPLOAD, policy, request)

    fun stateOf(infos: List<WorkInfo>): UploadJobState = when {
        infos.any { it.state == WorkInfo.State.RUNNING } -> UploadJobState.RUNNING
        infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } -> UploadJobState.WAITING
        else -> UploadJobState.NONE
    }

    fun stateFlow(workManager: WorkManager): Flow<UploadJobState> =
        workManager.getWorkInfosForUniqueWorkFlow(WorkNames.UPLOAD).map(::stateOf).distinctUntilChanged()

    suspend fun state(workManager: WorkManager): UploadJobState = withContext(Dispatchers.IO) {
        stateOf(workManager.getWorkInfosForUniqueWork(WorkNames.UPLOAD).get())
    }

    suspend fun isUnfinished(workManager: WorkManager, id: UUID): Boolean = withContext(Dispatchers.IO) {
        workManager.getWorkInfoById(id).get()?.state?.isFinished == false
    }
}
