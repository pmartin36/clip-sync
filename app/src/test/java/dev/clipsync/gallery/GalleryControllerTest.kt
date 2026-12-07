package dev.clipsync.gallery

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.picker.ProjectCreation
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.queuedItem
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GalleryControllerTest {
    @get:Rule val stores = TestStores()
    private val now = 1_800_000_000_000L
    private val clock = FakeClock(now)
    private val upload = FakeUploadScheduler()
    private val media = FakeMediaSource()
    private val graph by lazy { TestAppGraph(stores, clock = clock, uploadScheduler = upload) }
    private val settings get() = stores.settingsRepository
    private val closeables = mutableListOf<Closeable>()

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private fun name(s: String) = ProjectName.parse(s)!!
    private fun video(id: Long, at: Long = now - id * 1000) =
        MediaItem(id, "content://v/$id", "v$id.mp4", 10, at, "video/mp4", 65_000, false)
    private fun photo(id: Long) = MediaItem(id, "content://i/$id", "i$id.jpg", 10, now - id * 1000, "image/jpeg", null, false)

    private fun controller() = GalleryController(
        media, stores.taggedItemDao, graph.manualAdd, ProjectCreation.from(graph), graph.remoteOps,
        stores.projectCacheDao, settings, graph.formatters, Dispatchers.Unconfined,
    )

    private suspend fun loaded(current: String? = "ep1"): GalleryController {
        current?.let { settings.setCurrentProject(name(it)) }
        media.add(video(1), video(2), photo(3))
        return controller().also { it.load() }
    }

    private suspend fun server(): TestSshServer {
        val sv = TestSshServer("alice", graph.identity.publicKeyLine()).also { closeables.add(it) }
        settings.setUsername("alice"); settings.setPort(sv.port)
        settings.setAddresses(listOf(Address("lan", sv.host)))
        settings.setTrustedHostKeyFingerprint(sv.fingerprint)
        return sv
    }

    private suspend fun unreachable() {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
    }

    private suspend fun currentProject() = settings.current().currentProject?.value

    @Test fun firstLoadTargetsCurrentProjectAndQueriesVideosOnly() = runTest {
        val c = loaded()
        assertEquals(name("ep1"), c.state.value!!.target)
        assertEquals(listOf(true to false), media.allCalls)
        assertEquals(listOf(1L, 2L), c.state.value!!.media.map { it.mediaStoreId })
    }

    @Test fun loadBadgesItemTaggedToTarget() = runTest {
        settings.setCurrentProject(name("ep1"))
        stores.taggedItemDao.insertIgnore(queuedItem(video(1), "ep1", null))
        media.add(video(1), video(2))
        val c = controller().also { it.load() }
        assertEquals(GalleryBadge("in this project", true), c.state.value!!.badge(1))
    }

    @Test fun enablingPhotosReloadsWithPhotos() = runTest {
        val c = loaded()
        c.setFilters(GalleryFilters(videos = true, photos = true))
        assertEquals(listOf(true to false, true to true), media.allCalls)
        assertEquals(setOf(1L, 2L, 3L), c.state.value!!.visible.map { it.mediaStoreId }.toSet())
    }

    @Test fun hideSyncedDoesNotReloadAndHidesTaggedItem() = runTest {
        settings.setCurrentProject(name("ep1"))
        stores.taggedItemDao.insertIgnore(queuedItem(video(1), "ep1", null))
        media.add(video(1), video(2))
        val c = controller().also { it.load() }
        c.setFilters(GalleryFilters(videos = true, photos = false, hideSynced = true))
        assertEquals(1, media.allCalls.size)
        assertEquals(listOf(2L), c.state.value!!.visible.map { it.mediaStoreId })
    }

    @Test fun toggleTwoThenButtonReadsAddTwoToTarget() = runTest {
        val c = loaded()
        c.toggle(1); c.toggle(2)
        assertEquals("Add 2 to ep1", c.state.value!!.buttonText)
    }

    @Test fun toggleDaySelectsEveryItemOfTheDay() = runTest {
        val c = loaded()
        val day = c.state.value!!.days(graph.formatters).single().day
        c.toggleDay(day)
        assertEquals(setOf(1L, 2L), c.state.value!!.selected)
        assertEquals(DayAction.CLEAR, c.state.value!!.days(graph.formatters).single().action)
    }

    @Test fun pickSetsTargetOnlyAndClosesSheet() = runTest {
        val c = loaded()
        c.toggle(1)
        c.openSheet()
        c.pick(name("ep2"))
        assertEquals(name("ep2"), c.state.value!!.target)
        assertEquals("Add 1 to ep2", c.state.value!!.buttonText)
        assertFalse(c.view.first()!!.sheetOpen)
        assertEquals("ep1", currentProject())
    }

    @Test fun createWithServerUpMakesFolderAndTargetsNewProject() = runTest {
        val sv = server()
        val c = loaded()
        c.create(name("ep3"))
        assertTrue(Files.isDirectory(sv.homePath().resolve("Videos/YouTube/ep3")))
        assertEquals(false, stores.projectCacheDao.all().first().single { it.name == "ep3" }.pendingCreate)
        assertEquals(name("ep3"), c.state.value!!.target)
        assertEquals("ep1", currentProject())
    }

    @Test fun createOfflineUpsertsPendingEntryAndTargetsNewProject() = runTest {
        unreachable()
        val c = loaded()
        c.create(name("ep3"))
        assertEquals(ProjectCacheEntry("ep3", 0, now, now, true), stores.projectCacheDao.all().first().single { it.name == "ep3" })
        assertEquals(name("ep3"), c.state.value!!.target)
        assertEquals("ep1", currentProject())
    }

    @Test fun openSheetWithServerUpListsFoldersAndMarksTarget() = runTest {
        val sv = server()
        Files.createDirectories(sv.homePath().resolve("Videos/YouTube/ep1"))
        Files.createDirectories(sv.homePath().resolve("Videos/YouTube/ep2"))
        val c = loaded()
        c.openSheet()
        val s = c.sheet.first { it.rows.size == 2 }
        assertEquals(setOf("ep1", "ep2"), s.rows.map { it.name.value }.toSet())
        assertEquals(listOf("ep1"), s.rows.filter { it.selected }.map { it.name.value })
        assertFalse(s.offline)
        assertTrue(c.view.first()!!.sheetOpen)
    }

    @Test fun openSheetOfflineKeepsCacheAndSetsOffline() = runTest {
        unreachable()
        stores.projectCacheDao.upsert(ProjectCacheEntry("ep1", 3, 1_000L, 1_000L, false))
        val c = loaded()
        c.openSheet()
        val s = c.sheet.first { it.offline }
        assertEquals(listOf("ep1"), s.rows.map { it.name.value })
    }

    @Test fun sheetHelperDoesNotPromiseSwitchingCurrentProject() = runTest {
        stores.projectCacheDao.upsert(ProjectCacheEntry("ep1", 3, 1_000L, 1_000L, false))
        val c = loaded()
        c.openSheet()
        val helper = c.sheet.first { it.rows.isNotEmpty() }.helper
        assertFalse(helper.orEmpty().contains("switches to it"))
        assertEquals("Creates ~/Videos/YouTube/desk-tour without changing the current project.", helper)
        assertEquals(GalleryCopy.createHelper(settings.current().projectsFolder, "desk-tour"), helper)
    }

    @Test fun taggedItemIsNotSelectedAndAddQueuesOnlyUntaggedInTarget() = runTest {
        settings.setCurrentProject(name("ep1"))
        stores.taggedItemDao.insertIgnore(queuedItem(video(1), "ep1", null))
        media.add(video(1), video(2), video(3))
        val c = controller().also { it.load() }
        c.pick(name("ep2"))
        c.toggle(1); c.toggle(2); c.toggle(3)
        assertEquals("Add 2 to ep2", c.state.value!!.buttonText)
        assertTrue(c.add())
        val rows = stores.taggedItemDao.byMediaStoreIds(listOf(1, 2, 3)).associateBy { it.mediaStoreId }
        assertEquals(3, rows.size)
        assertEquals("ep1", rows.getValue(1).project)
        assertEquals("ep2", rows.getValue(2).project)
        assertEquals("ep2", rows.getValue(3).project)
        assertEquals(ItemState.QUEUED, rows.getValue(2).state)
        assertEquals(ItemState.QUEUED, rows.getValue(3).state)
        assertTrue(c.finished.value)
    }

    @Test fun closeSheetClosesIt() = runTest {
        val c = loaded()
        c.openSheet()
        c.closeSheet()
        assertFalse(c.view.first()!!.sheetOpen)
    }

    @Test fun addQueuesSelectionInTargetClearsExclusionSyncsAndFinishes() = runTest {
        val c = loaded()
        stores.exclusionDao.insert(1)
        c.pick(name("ep2"))
        c.toggle(1); c.toggle(2)
        assertTrue(c.add())
        val rows = stores.taggedItemDao.byMediaStoreIds(listOf(1, 2))
        assertEquals(setOf(1L, 2L), rows.map { it.mediaStoreId }.toSet())
        assertTrue(rows.all { it.project == "ep2" && it.state == ItemState.QUEUED })
        assertFalse(stores.exclusionDao.contains(1))
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
        assertTrue(c.finished.value)
        assertEquals("ep1", currentProject())
    }

    @Test fun addWithNothingSelectedDoesNothing() = runTest {
        val c = loaded()
        assertFalse(c.add())
        assertEquals(0, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
        assertTrue(stores.taggedItemDao.byMediaStoreIds(listOf(1, 2)).isEmpty())
        assertFalse(c.finished.value)
    }

    @Test fun addWithNoTargetDoesNothing() = runTest {
        val c = loaded(current = null)
        c.toggle(1)
        assertFalse(c.add())
        assertEquals(0, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
        assertFalse(c.finished.value)
        assertNotNull(c.state.value)
    }
}
