package dev.clipsync.app

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.ClipSyncApp
import dev.clipsync.TestApplication
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.Session
import dev.clipsync.tagging.MediaItem
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.notify.NotifyGraph
import dev.clipsync.notify.StatusNotification
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.work.ModeEnforcerRegistry
import dev.clipsync.widget.WidgetGraph
import dev.clipsync.work.ModeGraph
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StartupSequenceTest {
    @get:Rule val stores = TestStores()

    @After fun tearDown() {
        AppGraphs.reset(); ModeGraph.reset(); CommandsGraph.reset(); NotifyGraph.reset(); WidgetGraph.reset(); ModeEnforcerRegistry.reset()
    }

    private val log = CopyOnWriteArrayList<String>()

    private fun sequence(
        reconcile: suspend () -> Unit = { log.add("reconcile") },
        onAppStart: suspend () -> Unit = { log.add("onAppStart") },
    ) = StartupSequence(
        createChannel = { log.add("channel") },
        ensureKey = { log.add("key") },
        registerCommands = { log.add("commands") },
        startRefresher = { log.add("refresher") },
        startWidgetRefresher = { log.add("widget") },
        reconcile = reconcile,
        onAppStart = onAppStart,
    )

    @Test fun runsSynchronousStepsInOrderBeforeReturning() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        sequence().run(scope)
        assertEquals(listOf("channel", "key", "commands", "refresher", "widget"), log.toList())
    }

    @Test fun registersCommandsBeforeStartingRefresher() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        sequence().run(scope)
        assertTrue(log.indexOf("commands") in 0 until log.indexOf("refresher"))
    }

    @Test fun startsWidgetRefresherRightAfterNotificationRefresherAndBeforeReconcile() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        sequence().run(scope)
        advanceUntilIdle()
        assertEquals(listOf("refresher", "widget", "reconcile"), log.filter { it in setOf("refresher", "widget", "reconcile") })
    }

    @Test fun onAppStartWaitsForReconcile() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        sequence(reconcile = { log.add("reconcile-start"); gate.await(); log.add("reconcile") }).run(scope)
        advanceUntilIdle()
        assertFalse(log.contains("onAppStart"))
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("reconcile-start", "reconcile", "onAppStart"), log.drop(5))
    }

    @Test fun reconcileFailureStillRunsOnAppStartAndDoesNotEscape() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val job = sequence(reconcile = { throw IllegalStateException("boom") }).run(scope)
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertFalse(job.isCancelled)
        assertTrue(log.contains("onAppStart"))
    }

    @Test fun onAppStartFailureDoesNotEscape() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val job = sequence(onAppStart = { throw IllegalStateException("boom") }).run(scope)
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertFalse(job.isCancelled)
    }

    @Test fun forAppWiresGraphsAndNeverRequestsUpload() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val upload = FakeUploadScheduler()
        val mode = FakeModeScheduler()
        val graph = TestAppGraph(stores, uploadScheduler = upload)
        AppGraphs.install(graph)
        ModeGraph.install(mode)
        stores.settingsRepository.setCurrentProject(ProjectName.parse("p")!!)
        stores.taggedItemDao.insertIgnore(
            TaggedItem(
                mediaStoreId = 1, contentUri = "content://m/1", displayName = "n.mp4", sizeBytes = 100,
                dateAddedMillis = 1, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = null,
                state = ItemState.QUEUED, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            StartupSequence.forApp(ctx, scope).run(scope).join()
        } finally {
            scope.cancel()
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        assertNotNull(nm.getNotificationChannel(StatusNotification.CHANNEL_ID))
        assertTrue(File(ctx.filesDir, "ssh/id_ed25519").exists() || File(stores.context.filesDir, "ssh/id_ed25519").exists())
        assertSame(CommandsGraph.commands(ctx), ModeEnforcerRegistry.get())
        assertTrue(graph.calls.contains("reconcile"))
        assertEquals(1, mode.calls.count { it is ModeCall.EnsureModeJobs })
        assertEquals(emptyList<FakeUploadScheduler.Call>(), upload.calls)
    }

    @Test fun forAppWithModeOnAndReconcileInsertingItemNeverRequestsUpload() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val start = 10_000_000L
        val minute = 60_000L
        val clock = FakeClock(start)
        val media = FakeMediaSource()
        val upload = FakeUploadScheduler()
        val mode = FakeModeScheduler()
        val graph = TestAppGraph(stores, clock = clock, mediaSource = media, uploadScheduler = upload)
        AppGraphs.install(graph)
        ModeGraph.install(mode)
        stores.settingsRepository.setCurrentProject(ProjectName.parse("p")!!)
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = start, endedAt = null))
        media.add(MediaItem(1, "content://m/1", "c1.mp4", 10, start + minute, "video/mp4", 1L, false))
        clock.nowMillis = start + 5 * minute
        assertFalse(stores.taggedItemDao.hasPending())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            StartupSequence.forApp(ctx, scope).run(scope).join()
        } finally {
            scope.cancel()
        }
        assertTrue(graph.calls.contains("reconcile"))
        assertTrue(stores.taggedItemDao.hasPending())
        assertNotNull(stores.sessionDao.active())
        assertTrue((mode.calls.last() as ModeCall.EnsureModeJobs).modeOn)
        assertEquals(emptyList<FakeUploadScheduler.Call>(), upload.calls)
    }

    @Test fun applicationUnderTestIsTestApplication() {
        assertTrue(ApplicationProvider.getApplicationContext<Context>() is TestApplication)
    }

    @Test fun clipSyncAppOnCreateUnderRobolectricBuildsNoProductionGraph() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppGraphs.reset()
        ClipSyncApp().onCreate()
        assertFalse(AppGraphs.productionBuilt)
        AppGraphs.get(ctx)
        assertTrue(AppGraphs.productionBuilt)
    }

    @Test fun robolectricPropertiesKeepSdkAndConscryptAndNameTestApplication() {
        val lines = File("src/test/resources/robolectric.properties").readLines().map { it.trim() }
        assertTrue(lines.contains("sdk=36"))
        assertTrue(lines.contains("conscryptMode=OFF"))
        assertTrue(lines.contains("application=dev.clipsync.TestApplication"))
    }
}
