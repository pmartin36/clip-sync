package dev.clipsync.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkerParameters
import dev.clipsync.data.Settings
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StubUploadWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = Result.success()
}

class UploadWorkTest {
    private fun req(s: Settings, delay: Long = 0, expedited: Boolean = false) =
        UploadWork.request(StubUploadWorker::class.java, s, delay, expedited)

    @Test fun mobileDataAllowedGivesConnected() =
        assertEquals(NetworkType.CONNECTED, req(Settings(allowMobileData = true)).workSpec.constraints.requiredNetworkType)

    @Test fun uploadNowGivesConnected() =
        assertEquals(NetworkType.CONNECTED, req(Settings(uploadNowActive = true)).workSpec.constraints.requiredNetworkType)

    @Test fun defaultsGiveUnmetered() =
        assertEquals(NetworkType.UNMETERED, req(Settings()).workSpec.constraints.requiredNetworkType)

    @Test fun initialDelayIsApplied() =
        assertEquals(TimeUnit.SECONDS.toMillis(45), req(Settings(), delay = 45).workSpec.initialDelay)

    @Test fun noDelayByDefault() = assertEquals(0L, req(Settings()).workSpec.initialDelay)

    @Test fun tagIsUploadName() = assertTrue(WorkNames.UPLOAD in req(Settings()).tags)

    @Test fun backoffIsLinearThirtySeconds() {
        val spec = req(Settings()).workSpec
        assertEquals(BackoffPolicy.LINEAR, spec.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(30), spec.backoffDelayDuration)
    }

    @Test fun notExpeditedByDefault() = assertFalse(req(Settings()).workSpec.expedited)

    @Test fun expeditedRunsAsNonExpeditedOutOfQuota() {
        val spec = req(Settings(), expedited = true).workSpec
        assertTrue(spec.expedited)
        assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy)
    }

    @Test(expected = IllegalArgumentException::class)
    fun expeditedWithDelayIsRejected() { req(Settings(), delay = 5, expedited = true) }

    @Test(expected = IllegalArgumentException::class)
    fun negativeDelayIsRejected() { req(Settings(), delay = -1) }
}
