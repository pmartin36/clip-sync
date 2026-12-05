package dev.clipsync.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import dev.clipsync.core.Clock
import dev.clipsync.platform.MediaStoreQuery
import java.util.concurrent.TimeUnit

interface ModeScheduler {
    suspend fun onModeStarted(tagPhotos: Boolean, deadline: Long?)
    suspend fun onModeStopped()
    suspend fun onDeadlineChanged(deadline: Long?)
    suspend fun onTriggerUrisChanged(tagPhotos: Boolean)
    suspend fun ensureModeJobs(modeOn: Boolean, tagPhotos: Boolean, deadline: Long?)
}

class AndroidModeScheduler(context: Context, private val clock: Clock) : ModeScheduler {
    private val appContext = context.applicationContext

    private fun wm() = WorkManager.getInstance(appContext)

    override suspend fun onModeStarted(tagPhotos: Boolean, deadline: Long?) {
        enqueueTrigger(wm(), tagPhotos, ExistingWorkPolicy.REPLACE)
        setAutoOff(deadline)
    }

    override suspend fun onModeStopped() {
        wm().cancelUniqueWork(WorkNames.MEDIA).await()
        wm().cancelUniqueWork(WorkNames.AUTO_OFF).await()
    }

    override suspend fun onDeadlineChanged(deadline: Long?) = setAutoOff(deadline)

    override suspend fun onTriggerUrisChanged(tagPhotos: Boolean) =
        enqueueTrigger(wm(), tagPhotos, ExistingWorkPolicy.REPLACE)

    override suspend fun ensureModeJobs(modeOn: Boolean, tagPhotos: Boolean, deadline: Long?) {
        if (!modeOn) {
            onModeStopped()
            return
        }
        enqueueTrigger(wm(), tagPhotos, ExistingWorkPolicy.KEEP)
        setAutoOff(deadline)
    }

    private suspend fun setAutoOff(deadline: Long?) {
        if (deadline == null) {
            wm().cancelUniqueWork(WorkNames.AUTO_OFF).await()
            return
        }
        val request = OneTimeWorkRequestBuilder<AutoOffWorker>()
            .setInitialDelay((deadline - clock.now()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        wm().enqueueUniqueWork(WorkNames.AUTO_OFF, ExistingWorkPolicy.REPLACE, request).await()
    }

    companion object {
        const val TRIGGER_UPDATE_DELAY_SECONDS = 5L
        const val TRIGGER_MAX_DELAY_SECONDS = 30L

        fun triggerRequest(tagPhotos: Boolean): OneTimeWorkRequest {
            val constraints = Constraints.Builder().apply {
                MediaStoreQuery.triggerUris(tagPhotos).forEach { addContentUriTrigger(it, true) }
                setTriggerContentUpdateDelay(TRIGGER_UPDATE_DELAY_SECONDS, TimeUnit.SECONDS)
                setTriggerContentMaxDelay(TRIGGER_MAX_DELAY_SECONDS, TimeUnit.SECONDS)
            }.build()
            return OneTimeWorkRequestBuilder<MediaTriggerWorker>().setConstraints(constraints).build()
        }

        suspend fun enqueueTrigger(workManager: WorkManager, tagPhotos: Boolean, policy: ExistingWorkPolicy) {
            workManager.enqueueUniqueWork(WorkNames.MEDIA, policy, triggerRequest(tagPhotos)).await()
        }
    }
}
