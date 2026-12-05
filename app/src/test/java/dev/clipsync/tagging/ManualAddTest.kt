package dev.clipsync.tagging

import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.Session
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.FakeUploadScheduler.Call
import dev.clipsync.testing.TestStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualAddTest {
    @get:Rule val stores = TestStores()
    private val scheduler = FakeUploadScheduler()
    private fun add() = ManualAdd(stores.taggedItemDao, stores.exclusionDao, scheduler)
    private fun clip(id: Long) = MediaItem(id, "content://m/$id", "c$id.mp4", 100 + id, 5_000 + id, "video/mp4", 7L, false)
    private fun name(s: String) = ProjectName.parse(s)!!

    @Test fun nonCurrentTargetKeepsCurrentProjectAndSession() = runTest {
        stores.settingsRepository.setCurrentProject(name("ep1"))
        val sid = stores.sessionDao.insert(Session(project = "ep1", startedAt = 1, endedAt = null))
        add().add(listOf(clip(1)), name("ep9"))
        assertEquals("ep9", stores.taggedItemDao.byMediaStoreId(1)!!.project)
        assertEquals(name("ep1"), stores.settingsRepository.current().currentProject)
        val active = stores.sessionDao.active()!!
        assertEquals(sid, active.id); assertNull(active.endedAt)
        assertEquals(1, stores.sessionDao.all().size)
    }

    @Test fun createsQueuedNullSessionRows() = runTest {
        assertEquals(2, add().add(listOf(clip(1), clip(2)), name("ep2")))
        val r = stores.taggedItemDao.byMediaStoreId(2)!!
        assertEquals(ItemState.QUEUED, r.state); assertNull(r.sessionId)
        assertEquals(0L, r.bytesUploaded); assertEquals(0, r.attempts)
        assertEquals("c2.mp4", r.displayName); assertEquals(102L, r.sizeBytes)
    }

    @Test fun clearsExclusions() = runTest {
        stores.exclusionDao.insert(1)
        add().add(listOf(clip(1), clip(2)), name("ep2"))
        assertEquals(emptyList<Long>(), stores.exclusionDao.all())
    }

    @Test fun syncNowExactlyOnce() = runTest {
        add().add(listOf(clip(1), clip(2)), name("ep2"))
        assertEquals(listOf(Call.SYNC_NOW), scheduler.calls)
    }

    @Test fun existingTaggedItemKeepsRow() = runTest {
        stores.taggedItemDao.insertIgnore(queuedItem(clip(1), "a", null))
        assertEquals(0, add().add(listOf(clip(1)), name("b")))
        assertEquals("a", stores.taggedItemDao.byMediaStoreId(1)!!.project)
    }

    @Test fun emptyListDoesNothing() = runTest {
        assertEquals(0, add().add(emptyList(), name("ep2")))
        assertEquals(emptyList<Call>(), scheduler.calls)
    }

    @Test fun manualAddRacingUntagLeavesConsistentState() = runTest {
        val rowId = stores.taggedItemDao.insertIgnore(queuedItem(clip(1), "ep1", null))
        val untag = Untag(
            stores.sessionDao, stores.taggedItemDao, stores.exclusionDao, stores.settingsRepository,
            dev.clipsync.ssh.Router(stores.settingsRepository, dev.clipsync.ssh.AddressConnector(
                dev.clipsync.ssh.SshIdentity(java.nio.file.Files.createTempDirectory("clipsync-id").toFile()))),
            stores.projectCacheDao, dev.clipsync.core.FakeClock(10_000),
        )
        var d: Deferred<UntagResult>? = null
        val racing = object : ExclusionDao by stores.exclusionDao {
            override suspend fun delete(mediaStoreId: Long) {
                stores.exclusionDao.delete(mediaStoreId)
                d = CoroutineScope(Dispatchers.IO).async { untag.untag(rowId) }
                withContext(Dispatchers.IO) { withTimeoutOrNull(500) { d!!.await() } }
            }
        }
        ManualAdd(stores.taggedItemDao, racing, scheduler).add(listOf(clip(1)), name("ep1"))
        withContext(Dispatchers.IO) { d!!.await() }
        val hasRow = stores.taggedItemDao.byMediaStoreId(1) != null
        val excluded = stores.exclusionDao.contains(1)
        assertFalse("row=$hasRow excluded=$excluded", hasRow && excluded)
    }
}
