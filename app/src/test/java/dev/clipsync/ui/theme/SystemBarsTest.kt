package dev.clipsync.ui.theme

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.gallery.GalleryActivity
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.FirstRunGraph
import dev.clipsync.ui.MainActivity
import dev.clipsync.ui.ScreenIntents
import dev.clipsync.widget.WidgetConfigureActivity
import dev.clipsync.work.ModeEnforcerRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class PlainBarsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        SystemBars.install(this)
        super.onCreate(savedInstanceState)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "notnight")
class SystemBarsTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(7_000_000L)
    private val upload = FakeUploadScheduler()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After fun tearDown() {
        AppGraphs.reset(); FirstRunGraph.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset()
    }

    private fun installGraph(media: FakeMediaSource? = null) {
        val graph = if (media == null) TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        else TestAppGraph(stores, clock = clock, uploadScheduler = upload, mediaSource = media)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, FakeModeScheduler(), upload, graph.untag, stores.settingsRepository, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
    }

    private fun assertLightIcons(window: Window) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        assertFalse("status bar icons dark", c.isAppearanceLightStatusBars)
        assertFalse("navigation bar icons dark", c.isAppearanceLightNavigationBars)
    }

    @Test fun mainActivityHasLightBarIcons() {
        installGraph()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertLightIcons(a.window)
    }

    @Test fun settingsActivityHasLightBarIcons() {
        installGraph()
        val a = Robolectric.buildActivity(SettingsActivity::class.java, ScreenIntents.settings(context)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertLightIcons(a.window)
    }

    @Test fun pickerActivityHasLightBarIcons() {
        installGraph()
        val a = Robolectric.buildActivity(PickerActivity::class.java, ScreenIntents.picker(context)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertLightIcons(a.window)
    }

    @Test fun galleryActivityHasLightBarIcons() {
        runBlocking { stores.settingsRepository.setCurrentProject(ProjectName.parse("ep1")!!) }
        installGraph(FakeMediaSource())
        val a = Robolectric.buildActivity(GalleryActivity::class.java, ScreenIntents.gallery(context)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertLightIcons(a.window)
    }

    @Test fun widgetConfigureActivityHasLightBarIcons() {
        val i = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 42)
        val a = Robolectric.buildActivity(WidgetConfigureActivity::class.java, i).create().get()
        assertLightIcons(a.window)
    }

    @Test fun installOnPlainActivityInLightMode() {
        val a = Robolectric.buildActivity(PlainBarsActivity::class.java).setup().get()
        assertLightIcons(a.window)
    }

    @Test @Config(qualifiers = "night") fun installOnPlainActivityInNightMode() {
        val a = Robolectric.buildActivity(PlainBarsActivity::class.java).setup().get()
        assertLightIcons(a.window)
    }
}
