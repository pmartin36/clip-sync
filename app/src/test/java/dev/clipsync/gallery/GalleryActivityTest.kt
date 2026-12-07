package dev.clipsync.gallery

import android.app.Activity
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.tagging.MediaItem
import dev.clipsync.ui.ScreenIntents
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
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class GalleryActivityTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(1_800_000_000_000L)
    private val upload = FakeUploadScheduler()
    private val media = FakeMediaSource()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val settings get() = stores.settingsRepository

    @After fun tearDown() { AppGraphs.reset() }

    private fun name(s: String) = ProjectName.parse(s)!!
    private fun video(id: Long) =
        MediaItem(id, "content://v/$id", "v$id.mp4", 10, clock.now() - id * 1000, "video/mp4", 65_000, false)

    private fun launch(): GalleryActivity {
        runBlocking { settings.setCurrentProject(name("ep1")) }
        media.add(video(1), video(2))
        AppGraphs.install(TestAppGraph(stores, clock = clock, uploadScheduler = upload, mediaSource = media))
        val a = Robolectric.buildActivity(GalleryActivity::class.java, ScreenIntents.gallery(context)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        return a
    }

    private fun await(a: Activity, done: () -> Boolean) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(50)
        }
    }

    private fun currentProject() = runBlocking { settings.current().currentProject?.value }

    @Test fun launchesAndStaysOpen() = assertFalse(launch().isFinishing)

    @Test fun backFinishes() {
        val a = launch()
        a.onBackPressedDispatcher.onBackPressed()
        assertTrue(a.isFinishing)
    }

    @Test fun addQueuesSelectionInPickedTargetAndFinishes() {
        val a = launch()
        runBlocking { stores.exclusionDao.insert(1) }
        a.pickTarget(name("ep2"))
        a.toggle(1); a.toggle(2)
        a.add()
        await(a) { a.isFinishing }
        assertTrue(a.isFinishing)
        val rows = runBlocking { stores.taggedItemDao.byMediaStoreIds(listOf(1, 2)) }
        assertEquals(listOf("ep2", "ep2"), rows.map { it.project })
        assertFalse(runBlocking { stores.exclusionDao.contains(1) })
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
        assertEquals("ep1", currentProject())
    }

    @Test fun secondAddWhileFirstRunsIsIgnored() {
        val a = launch()
        a.toggle(1)
        a.add(); a.add()
        await(a) { a.isFinishing }
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
    }

    @Test fun createTargetOfflineKeepsActivityOpenAndCurrentProject() {
        val a = launch()
        a.createTarget(name("ep3"))
        await(a) { runBlocking { stores.projectCacheDao.all().first().any { it.name == "ep3" } } }
        val e = runBlocking { stores.projectCacheDao.all().first().single { it.name == "ep3" } }
        assertEquals(ProjectCacheEntry("ep3", 0, clock.now(), clock.now(), true), e)
        assertEquals(name("ep3"), a.controller.state.value!!.target)
        assertFalse(a.isFinishing)
        assertEquals("ep1", currentProject())
    }

    @Test fun activitySourceDoesNotUseAppScope() {
        val src = SourceScan.mainKotlinFiles().single { it.path.endsWith("gallery/GalleryActivity.kt") }.readText()
        assertFalse(SourceScan.codeOnly(src).contains("appScope"))
    }
}
