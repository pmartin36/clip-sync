package dev.clipsync.work

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.clipsync.core.FakeClock
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.app.AppGraphs
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModeSchedulerTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var wm: WorkManager
    private val now = 1_000_000L
    private val clock = FakeClock(now)
    private lateinit var scheduler: AndroidModeScheduler

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(Executors.newCachedThreadPool()).build())
        wm = WorkManager.getInstance(context)
        scheduler = AndroidModeScheduler(context, clock)
    }

    @After fun tearDown() {
        ModeGraph.reset()
        AppGraphs.reset()
    }

    private fun unfinished(name: String) = wm.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }
    private fun spec(id: UUID) = WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(id.toString())!!
    private fun triggerUris(id: UUID) = spec(id).constraints.contentUriTriggers.map { it.uri to it.isTriggeredForDescendants }.toSet()

    private val video = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val image = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    @Test fun startVideoOnlyEnqueuesTriggerWithVideoUriAndDelays() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        val t = unfinished(WorkNames.MEDIA).single()
        assertEquals(setOf(video to true), triggerUris(t.id))
        assertEquals(5_000L, spec(t.id).constraints.contentTriggerUpdateDelayMillis)
        assertEquals(30_000L, spec(t.id).constraints.contentTriggerMaxDelayMillis)
        assertEquals(MediaTriggerWorker::class.java.name, spec(t.id).workerClassName)
    }

    @Test fun startEnqueuesAutoOffWithDelayToDeadline() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        val a = unfinished(WorkNames.AUTO_OFF).single()
        assertEquals(60_000L, spec(a.id).initialDelay)
        assertEquals(AutoOffWorker::class.java.name, spec(a.id).workerClassName)
    }

    @Test fun startWithPhotosAndNoDeadlineUsesBothUrisAndNoAutoOff() = runBlocking {
        scheduler.onModeStarted(true, null)
        assertEquals(setOf(video to true, image to true), triggerUris(unfinished(WorkNames.MEDIA).single().id))
        assertTrue(unfinished(WorkNames.AUTO_OFF).isEmpty())
    }

    @Test fun stopCancelsBoth() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        scheduler.onModeStopped()
        assertTrue(unfinished(WorkNames.MEDIA).isEmpty())
        assertTrue(unfinished(WorkNames.AUTO_OFF).isEmpty())
    }

    @Test fun deadlineChangedReplacesAutoOffDelay() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        scheduler.onDeadlineChanged(now + 120_000)
        assertEquals(120_000L, spec(unfinished(WorkNames.AUTO_OFF).single().id).initialDelay)
    }

    @Test fun deadlineChangedToNullCancelsAutoOff() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        scheduler.onDeadlineChanged(null)
        assertTrue(unfinished(WorkNames.AUTO_OFF).isEmpty())
    }

    @Test fun passedDeadlineClampsDelayToZero() = runBlocking {
        scheduler.onModeStarted(false, null)
        scheduler.onDeadlineChanged(now - 5_000)
        val spec = wm.getWorkInfosForUniqueWork(WorkNames.AUTO_OFF).get().single()
        assertEquals(0L, spec(spec.id).initialDelay)
    }

    @Test fun triggerUrisChangedReplacesTriggerWithBothUris() = runBlocking {
        scheduler.onModeStarted(false, null)
        val old = unfinished(WorkNames.MEDIA).single().id
        scheduler.onTriggerUrisChanged(true)
        val t = unfinished(WorkNames.MEDIA).single()
        assertNotEquals(old, t.id)
        assertEquals(setOf(video to true, image to true), triggerUris(t.id))
    }

    @Test fun ensureModeJobsOffCancelsStaleWork() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        scheduler.ensureModeJobs(false, false, null)
        assertTrue(unfinished(WorkNames.MEDIA).isEmpty())
        assertTrue(unfinished(WorkNames.AUTO_OFF).isEmpty())
    }

    @Test fun ensureModeJobsOnKeepsTriggerAndReplacesAutoOff() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        val id = unfinished(WorkNames.MEDIA).single().id
        scheduler.ensureModeJobs(true, false, now + 90_000)
        assertEquals(id, unfinished(WorkNames.MEDIA).single().id)
        assertEquals(90_000L, spec(unfinished(WorkNames.AUTO_OFF).single().id).initialDelay)
    }

    @Test fun ensureModeJobsOnWithNullDeadlineCancelsAutoOff() = runBlocking {
        scheduler.onModeStarted(false, now + 60_000)
        scheduler.ensureModeJobs(true, false, null)
        assertTrue(unfinished(WorkNames.AUTO_OFF).isEmpty())
    }

    @Test fun graphReturnsInstalledFakeUntilReset() {
        val fake = FakeModeScheduler()
        ModeGraph.install(fake)
        assertSame(fake, ModeGraph.scheduler(context))
        ModeGraph.reset()
        AppGraphs.install(TestAppGraph(stores))
        val a = ModeGraph.scheduler(context)
        assertTrue(a is AndroidModeScheduler)
        assertSame(a, ModeGraph.scheduler(context))
    }
}
