package dev.clipsync.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.ScreenIntents
import dev.clipsync.work.ModeEnforcerRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SettingsActivityTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(7_000_000L)
    private val upload = FakeUploadScheduler()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val settings get() = stores.settingsRepository
    private lateinit var graph: TestAppGraph

    @After fun tearDown() { AppGraphs.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset() }

    private fun launchController(): ActivityController<SettingsActivity> {
        graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, FakeModeScheduler(), upload, graph.untag, settings, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
        val c = Robolectric.buildActivity(SettingsActivity::class.java, ScreenIntents.settings(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        return c
    }

    private fun await(condition: () -> Boolean) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(50)
        }
    }

    private fun ignoring(on: Boolean) =
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, on)

    @Test fun launchesAndStaysOpen() = assertFalse(launchController().get().isFinishing)

    @Test fun backFinishesAndStartsNothing() {
        val a = launchController().get()
        a.back()
        assertTrue(a.isFinishing)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun batteryRowIsTurnOnWhenRestricted() {
        ignoring(false)
        assertEquals("Turn on", launchController().get().batteryLabel)
    }

    @Test fun batteryRowIsOnWhenUnrestricted() {
        ignoring(true)
        assertEquals("On", launchController().get().batteryLabel)
    }

    @Test fun batteryRowRereadOnResume() {
        ignoring(false)
        val c = launchController()
        ignoring(true)
        c.pause().resume()
        assertEquals("On", c.get().batteryLabel)
    }

    @Test fun requestBatteryExemptionStartsSystemDialogIntent() {
        val a = launchController().get()
        a.requestBatteryExemption()
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, i.action)
        assertEquals("package:dev.clipsync", i.data.toString())
    }

    @Test fun shareKeyStartsChooserWithKeyLine() {
        val a = launchController().get()
        val line = graph.identity.publicKeyLine()
        await { a.controller.let { true } }
        a.shareKey()
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, i.action)
        @Suppress("DEPRECATION")
        val inner = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals(line, inner.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun copyKeyPutsKeyLineOnClipboard() {
        val a = launchController().get()
        a.copyKey()
        val cm = context.getSystemService(ClipboardManager::class.java)
        assertEquals(graph.identity.publicKeyLine(), cm.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test fun stoppingPersistsEditedFields() {
        val c = launchController()
        c.get().controller.onFieldChanged(SettingsField.USERNAME, "bob")
        c.pause().stop()
        await { runBlocking { settings.current().username } == "bob" }
        assertEquals("bob", runBlocking { settings.current().username })
    }

    @Test fun stopThenDestroyStillPersists() {
        val c = launchController()
        c.get().controller.onFieldChanged(SettingsField.USERNAME, "carol")
        c.pause().stop().destroy()
        await { runBlocking { settings.current().username } == "carol" }
        assertEquals("carol", runBlocking { settings.current().username })
    }

    @Test fun sourceHasNoAppScopeOrMainActivity() {
        val code = SourceScan.codeOnly(File("src/main/java/dev/clipsync/settings/SettingsActivity.kt").readText())
        assertFalse(code.contains("appScope"))
        assertFalse(code.contains("MainActivity"))
        assertNotNull(code)
    }
}
