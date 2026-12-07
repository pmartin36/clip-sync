package dev.clipsync.tagging

import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.TestStores
import dev.clipsync.upload.EngineFixture
import dev.clipsync.upload.FailingSourceReader
import dev.clipsync.upload.RunResult
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UntagTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    private fun untag() = Untag(
        stores.sessionDao, stores.taggedItemDao, stores.exclusionDao, stores.settingsRepository,
        dev.clipsync.ssh.Router(stores.settingsRepository, dev.clipsync.ssh.AddressConnector(f.identity)),
        stores.projectCacheDao, f.clock,
    )

    private fun clip(id: Long, at: Long) = MediaItem(id, "content://m/$id", "c$id.mp4", 10, at, "video/mp4", 1L, false)
    private suspend fun tag(id: Long, at: Long, session: Long?) =
        stores.taggedItemDao.insertIgnore(queuedItem(clip(id, at), "ep1", session))

    private suspend fun uploadDone(name: String, mediaId: Long): Long {
        val id = f.enqueue(name, f.bytes(5000), mediaId = mediaId)
        f.engine().run(f.network) { false }
        assertEquals(ItemState.DONE, stores.taggedItemDao.byId(id)!!.state)
        return id
    }

    @Test fun untagLastRemovesOnlyNewestOfActiveSession() = runTest {
        val closed = stores.sessionDao.insert(Session(project = "ep1", startedAt = 1, endedAt = 2))
        val active = stores.sessionDao.insert(Session(project = "ep1", startedAt = 3, endedAt = null))
        tag(1, 10, active); tag(2, 20, active); tag(3, 30, closed); tag(4, 40, null)
        assertEquals(UntagResult.REMOVED, untag().untagLast())
        assertNull(stores.taggedItemDao.byMediaStoreId(2))
        for (m in listOf(1L, 3L, 4L)) assertNotNull(stores.taggedItemDao.byMediaStoreId(m))
        assertEquals(listOf(2L), stores.exclusionDao.all())
    }

    @Test fun untagQueuedItemRemovesRowWithoutConnecting() = runTest {
        f.configure()
        val id = tag(1, 10, null)
        assertEquals(UntagResult.REMOVED, untag().untag(id))
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
        assertEquals(0, f.server.sessionsOpened)
    }

    @Test fun untagUnknownIdReturnsNothing() = runTest {
        assertEquals(UntagResult.NOTHING, untag().untag(999))
        assertEquals(emptyList<Long>(), stores.exclusionDao.all())
    }

    @Test fun untagDoneDeletesExactlyFinalFile() = runTest {
        f.configure()
        val a = uploadDone("a.mp4", 1)
        uploadDone("b.mp4", 2)
        Files.write(f.remote("ep1", "note.txt"), byteArrayOf(1))
        assertEquals(UntagResult.REMOVED, untag().untag(a))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        val left = Files.list(f.remote("ep1", "a.mp4").parent).use { s -> s.map { it.fileName.toString() }.sorted().toList() }
        assertEquals(listOf("b.mp4", "note.txt"), left)
        assertNull(stores.taggedItemDao.byId(a))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun untagDoneUnreachableChangesNothing() = runTest {
        f.configure()
        val id = uploadDone("a.mp4", 1)
        f.server.close()
        assertEquals(UntagResult.REMOTE_UNREACHABLE, untag().untag(id))
        assertEquals(ItemState.DONE, stores.taggedItemDao.byId(id)!!.state)
        assertFalse(stores.exclusionDao.contains(1))
    }

    @Test fun untagDoneHostKeyChangedChangesNothing() = runTest {
        f.configure()
        val id = uploadDone("a.mp4", 1)
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        assertEquals(UntagResult.REMOTE_UNREACHABLE, untag().untag(id))
        assertNotNull(stores.taggedItemDao.byId(id))
        assertFalse(stores.exclusionDao.contains(1))
        assertTrue(Files.exists(f.remote("ep1", "a.mp4")))
    }

    @Test fun untagDuringUploadLeavesNoFiles() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10 * 4096), mediaId = 1)
        val u = untag()
        var partExisted = false
        f.dao.onById = { n ->
            if (n == 2) {
                partExisted = Files.exists(f.remote("ep1", "a.mp4.part"))
                assertEquals(UntagResult.REMOVED, u.untag(id))
            }
        }
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertTrue(partExisted)
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun reconcileAfterUntagDoesNotReAdd() = runTest {
        val s = 10_000_000L
        stores.sessionDao.insert(Session(project = "p", startedAt = s, endedAt = s + 300_000))
        val media = FakeMediaSource().also { it.add(clip(1, s + 1000)) }
        val rec = { Reconciler(stores.sessionDao, stores.taggedItemDao, stores.exclusionDao, stores.settingsRepository, media, f.clock) }
        assertEquals(1, rec().reconcile())
        assertEquals(UntagResult.REMOVED, untag().untag(stores.taggedItemDao.byMediaStoreId(1)!!.id))
        assertEquals(0, rec().reconcile())
        assertNull(stores.taggedItemDao.byMediaStoreId(1))
    }

    private suspend fun interrupted(name: String = "a.mp4", mediaId: Long = 1): Long {
        f.configure()
        val id = f.enqueue(name, f.bytes(10 * 4096), mediaId = mediaId)
        assertEquals(RunResult.INTERRUPTED, f.engine().run(f.network) { f.dao.progress.any { it >= 8192 } })
        assertTrue(Files.exists(f.remote("ep1", "$name.part")))
        assertEquals(ItemState.UPLOADING, stores.taggedItemDao.byId(id)!!.state)
        return id
    }

    private fun assertNoRemoteFiles(name: String = "a.mp4") {
        assertFalse(Files.exists(f.remote("ep1", "$name.part")))
        assertFalse(Files.exists(f.remote("ep1", name)))
    }

    @Test fun untagRacingFinalRenameLeavesNoFiles() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(4096), mediaId = 1)
        val u = untag()
        var d: Deferred<UntagResult>? = null
        f.dao.afterById = { n, row ->
            if (n == 1 && row != null) {
                d = CoroutineScope(Dispatchers.IO).async { u.untag(id) }
                withContext(Dispatchers.IO) { withTimeoutOrNull(500) { d!!.await() } }
            }
        }
        f.engine().run(f.network) { false }
        assertEquals(UntagResult.REMOVED, withContext(Dispatchers.IO) { d!!.await() })
        assertNoRemoteFiles()
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun untagInterruptedItemDeletesPart() = runTest {
        val id = interrupted()
        assertEquals(UntagResult.REMOVED, untag().untag(id))
        assertNoRemoteFiles()
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun untagInterruptedItemResetToQueuedDeletesPart() = runTest {
        val id = interrupted()
        stores.taggedItemDao.resetUploadingToQueued()
        val row = stores.taggedItemDao.byId(id)!!
        assertEquals(ItemState.QUEUED, row.state)
        assertTrue(row.bytesUploaded > 0)
        assertEquals(UntagResult.REMOVED, untag().untag(id))
        assertNoRemoteFiles()
    }

    @Test fun untagFailedAttemptItemDeletesPart() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10 * 4096), mediaId = 1)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, failAfter = 8192)).run(f.network) { false })
        val row = stores.taggedItemDao.byId(id)!!
        assertEquals(ItemState.QUEUED, row.state)
        assertTrue(row.bytesUploaded > 0)
        assertTrue(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertEquals(UntagResult.REMOVED, untag().untag(id))
        assertNoRemoteFiles()
    }

    @Test fun untagInterruptedItemOfflineStillRemoves() = runTest {
        val id = interrupted()
        f.server.close()
        assertEquals(UntagResult.REMOVED, untag().untag(id))
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun reconcileRacingUntagDoesNotReAdd() = runTest {
        val s = 10_000_000L
        stores.sessionDao.insert(Session(project = "p", startedAt = s, endedAt = s + 300_000))
        val media = FakeMediaSource().also { it.add(clip(1, s + 1000)) }
        val rec = { m: MediaSource -> Reconciler(stores.sessionDao, stores.taggedItemDao, stores.exclusionDao, stores.settingsRepository, m, f.clock) }
        assertEquals(1, rec(media).reconcile())
        val rowId = stores.taggedItemDao.byMediaStoreId(1)!!.id
        stores.taggedItemDao.delete(rowId)
        val u = untag()
        var fired = false
        val racing = object : MediaSource {
            override fun all(includeVideos: Boolean, includePhotos: Boolean): List<MediaItem> = media.all(includeVideos, includePhotos)
            override fun query(fromMillis: Long, toMillis: Long, includePhotos: Boolean): List<MediaItem> {
                val r = media.query(fromMillis, toMillis, includePhotos)
                if (!fired) {
                    fired = true
                    runBlocking {
                        stores.taggedItemDao.insertIgnore(queuedItem(clip(1, s + 1000), "p", null))
                        u.untag(stores.taggedItemDao.byMediaStoreId(1)!!.id)
                    }
                }
                return r
            }
        }
        assertEquals(0, rec(racing).reconcile())
        assertNull(stores.taggedItemDao.byMediaStoreId(1))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun untagLastWithNoActiveSessionReturnsNothing() = runTest {
        val closed = stores.sessionDao.insert(Session(project = "ep1", startedAt = 1, endedAt = 2))
        tag(1, 10, closed)
        assertEquals(UntagResult.NOTHING, untag().untagLast())
        assertNotNull(stores.taggedItemDao.byMediaStoreId(1))
        assertEquals(emptyList<Long>(), stores.exclusionDao.all())
    }

    @Test fun untagLastActiveSessionWithoutItemsReturnsNothing() = runTest {
        stores.sessionDao.insert(Session(project = "ep1", startedAt = 1, endedAt = null))
        tag(1, 10, null)
        assertEquals(UntagResult.NOTHING, untag().untagLast())
        assertNotNull(stores.taggedItemDao.byMediaStoreId(1))
        assertEquals(emptyList<Long>(), stores.exclusionDao.all())
    }
}
