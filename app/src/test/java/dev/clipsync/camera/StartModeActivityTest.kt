package dev.clipsync.camera

import android.content.Intent
import android.os.Looper
import android.provider.MediaStore
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.picker.PickerActivity
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.work.ModeEnforcerRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class StartModeActivityTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(7_000_000L)
    private val upload = FakeUploadScheduler()
    private val launched = mutableListOf<ActivityController<StartModeActivity>>()

    @After fun tearDown() {
        launched.forEach { it.destroy() }
        AppGraphs.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset()
    }

    private fun install() {
        val graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, FakeModeScheduler(), upload, graph.untag, stores.settingsRepository, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
    }

    private fun launchAndAwaitStart(): Pair<StartModeActivity, Intent?> {
        install()
        val controller = Robolectric.buildActivity(StartModeActivity::class.java)
        launched += controller
        val a = controller.setup().get()
        var started: Intent? = null
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (started == null) started = shadowOf(a).nextStartedActivity
            if (started != null && a.isFinishing) return a to started
            Thread.sleep(25)
        }
        return a to started
    }

    @Test fun withProjectStartsModeThenOpensCameraInVideoModeAndFinishes() {
        runBlocking { stores.settingsRepository.setCurrentProject(ProjectName.parse("ep3")!!) }
        val (a, started) = launchAndAwaitStart()
        assertNotNull(runBlocking { stores.sessionDao.active() })
        assertEquals(MediaStore.INTENT_ACTION_VIDEO_CAMERA, started?.action)
        assertTrue(started!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(a.isFinishing)
    }

    @Test fun withoutProjectOpensPickerWithoutStartingModeOrCamera() {
        val (a, started) = launchAndAwaitStart()
        assertNull(runBlocking { stores.sessionDao.active() })
        assertEquals(PickerActivity::class.java.name, started?.component?.className)
        assertNull(shadowOf(a).nextStartedActivity)
        assertTrue(a.isFinishing)
    }

    @Test fun videoIntentIsVideoCameraActionInNewTask() {
        val i = CameraLaunch.videoIntent()
        assertEquals(MediaStore.INTENT_ACTION_VIDEO_CAMERA, i.action)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
