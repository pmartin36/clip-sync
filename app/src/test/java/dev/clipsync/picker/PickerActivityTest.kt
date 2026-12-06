package dev.clipsync.picker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.ScreenIntents
import dev.clipsync.work.ModeEnforcerRegistry
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PickerActivityTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(7_000_000L)
    private val upload = FakeUploadScheduler()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val settings get() = stores.settingsRepository

    @After fun tearDown() { AppGraphs.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset() }

    private fun launch(): PickerActivity = launchController().get()

    private fun launchController(): ActivityController<PickerActivity> {
        val graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, FakeModeScheduler(), upload, graph.untag, settings, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
        val activity = Robolectric.buildActivity(PickerActivity::class.java, ScreenIntents.picker(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun name(s: String) = ProjectName.parse(s)!!
    private fun currentProject() = runBlocking { settings.current().currentProject?.value }

    private fun awaitFinishing(a: Activity) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (a.isFinishing) return
            Thread.sleep(50)
        }
    }

    @Test fun launchesAndStaysOpen() = assertFalse(launch().isFinishing)

    @Test fun backFinishes() {
        val a = launch()
        a.onBackPressedDispatcher.onBackPressed()
        assertTrue(a.isFinishing)
    }

    @Test fun gearOpensSettings() {
        val a = launch()
        a.openSettings()
        val started = shadowOf(a).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, started.component!!.className)
        assertEquals(0, started.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertFalse(a.isFinishing)
    }

    @Test fun pickSwitchesProjectAndFinishes() {
        val a = launch()
        a.pick(name("park-vlog"))
        awaitFinishing(a)
        assertEquals("park-vlog", currentProject())
        assertTrue(a.isFinishing)
    }

    @Test fun createOfflineSwitchesAndFinishes() {
        val a = launch()
        a.create(name("desk-tour"))
        awaitFinishing(a)
        assertEquals("desk-tour", currentProject())
        assertEquals(
            ProjectCacheEntry("desk-tour", 0, clock.now(), clock.now(), true),
            runBlocking { stores.projectCacheDao.all().first().firstOrNull { it.name == "desk-tour" } },
        )
        assertTrue(a.isFinishing)
    }

    @Test fun createCompletesWhenDismissedBeforeItReturns() {
        val c = launchController()
        val a = c.get()
        a.create(name("desk-tour"))
        a.onBackPressedDispatcher.onBackPressed()
        c.pause().stop().destroy()
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (currentProject() == "desk-tour") return@repeat
            Thread.sleep(50)
        }
        assertEquals("desk-tour", currentProject())
    }

    @Test fun pickCompletesWhenDismissedBeforeItReturns() {
        val c = launchController()
        val a = c.get()
        a.pick(name("park-vlog"))
        a.onBackPressedDispatcher.onBackPressed()
        c.pause().stop().destroy()
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (currentProject() == "park-vlog") return@repeat
            Thread.sleep(50)
        }
        assertEquals("park-vlog", currentProject())
    }

    @Test fun secondTapIgnored() {
        val a = launch()
        a.pick(name("first"))
        a.pick(name("second"))
        awaitFinishing(a)
        assertEquals("first", currentProject())
    }

    @Test fun activityHasNoAppScope() {
        val file = File("src/main/java/dev/clipsync/picker/PickerActivity.kt")
        assertTrue("missing ${file.path}", file.exists())
        assertFalse(SourceScan.codeOnly(file.readText()).contains("appScope"))
    }

    @Test fun dimAmountMatchesMockup() = assertEquals(0.55f, launch().window.attributes.dimAmount, 0.0001f)

    @Test fun reusableContentSignatureAndNoCommands() {
        val file = File("src/main/java/dev/clipsync/picker/ProjectPickerContent.kt")
        assertTrue("missing ${file.path}", file.exists())
        val text = file.readText()
        val start = text.indexOf("fun ProjectPickerContent(")
        assertTrue(start >= 0)
        var depth = 0
        var end = start
        for (i in text.indexOf('(', start) until text.length) {
            if (text[i] == '(') depth++
            if (text[i] == ')' && --depth == 0) { end = i; break }
        }
        val params = text.substring(start, end)
        assertTrue(params, Regex("""onPick\s*:\s*\(\s*ProjectName\s*\)\s*->\s*Unit""").containsMatchIn(params))
        assertTrue(params, Regex("""selection\s*:\s*ProjectName\?""").containsMatchIn(params))
        val code = SourceScan.codeOnly(text)
        listOf("Commands", "CommandsGraph", "commands", "changeProject", "PickerController", "AppGraphs?").forEach {
            assertFalse("references $it", Regex("""\b$it\b""").containsMatchIn(code))
        }
    }
}
