package dev.clipsync.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import dev.clipsync.data.Settings
import dev.clipsync.status.SyncRunState
import dev.clipsync.testing.awaitLatest
import dev.clipsync.testing.collecting
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class BlockingStubWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        started.countDown()
        release.await()
        return Result.success()
    }
    companion object {
        @Volatile var started = CountDownLatch(1)
        @Volatile var release = CountDownLatch(1)
    }
}

@RunWith(RobolectricTestRunner::class)
class AndroidSyncStateSourceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var wm: WorkManager

    @Before fun setUp() {
        BlockingStubWorker.started = CountDownLatch(1)
        BlockingStubWorker.release = CountDownLatch(1)
        val config = Configuration.Builder().setExecutor(Executors.newCachedThreadPool()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        wm = WorkManager.getInstance(context)
    }

    private fun enqueue(delay: Long): OneTimeWorkRequest {
        val request = UploadWork.request(BlockingStubWorker::class.java, Settings(allowMobileData = true), delay)
        UploadWork.enqueue(wm, request, ExistingWorkPolicy.REPLACE).result.get()
        return request
    }

    @Test fun noWorkIsNone() = runTest {
        val seen = collecting(AndroidSyncStateSource(context).state)
        seen.awaitLatest(SyncRunState.NONE)
    }

    @Test fun delayedRequestIsWaiting() = runTest {
        val seen = collecting(AndroidSyncStateSource(context).state)
        enqueue(delay = 3600)
        seen.awaitLatest(SyncRunState.WAITING)
    }

    @Test fun runningWorkerIsRunningThenNoneAfterSuccess() = runTest {
        val seen = collecting(AndroidSyncStateSource(context).state)
        val request = enqueue(delay = 0)
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(request.id)
        seen.awaitLatest(SyncRunState.RUNNING)
        BlockingStubWorker.release.countDown()
        seen.awaitLatest(SyncRunState.NONE)
    }

    @Test fun stateSnapshotMatchesWorkInfos() = runTest {
        org.junit.Assert.assertEquals(SyncRunState.NONE, UploadWork.state(wm))
        enqueue(delay = 3600)
        org.junit.Assert.assertEquals(SyncRunState.WAITING, UploadWork.state(wm))
    }
}
