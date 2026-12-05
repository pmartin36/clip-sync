package dev.clipsync.status

import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.TestStores
import dev.clipsync.testing.awaitLast
import dev.clipsync.testing.awaitLatest
import dev.clipsync.testing.collecting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StatusRepositoryTest {
    @get:Rule val stores = TestStores()
    private val sync = FakeSyncStateSource()
    private val clock = FakeClock(1000)

    private fun repo(store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> = stores.statusStore) =
        StatusRepository(store, stores.sessionDao, stores.taggedItemDao, stores.settingsRepository, sync)

    private fun item(
        msId: Long, state: ItemState = ItemState.QUEUED, session: Long? = null, attempts: Int = 0,
    ) = TaggedItem(
        mediaStoreId = msId, contentUri = "content://m/$msId", displayName = "n$msId.mp4", sizeBytes = 100,
        dateAddedMillis = msId, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = session,
        state = state, bytesUploaded = 0, attempts = attempts, lastError = null, uploadedAt = null, routeUsed = null,
    )

    private suspend fun settle() = withContext(Dispatchers.Default) { delay(300) }

    @Test fun persistedFieldsSurviveFreshInstance() = runTest {
        val a = repo()
        a.setBlocked(BlockedReason.NO_ROUTE); a.setRetryStreak(3); a.markNoRouteSince(1000); a.markGaveUp()
        val b = repo(stores.reopenStatusStore())
        assertEquals(3, b.retryStreak())
        assertEquals(1000L, b.noRouteSince())
        val s = b.status.first()
        assertEquals(BlockedReason.NO_ROUTE, s.blockedReason)
        assertTrue(s.gaveUp)
    }

    @Test fun defaultsOnEmptyStore() = runTest {
        val r = repo()
        assertEquals(0, r.retryStreak())
        assertNull(r.noRouteSince())
        val s = r.status.first()
        assertEquals(BlockedReason.NONE, s.blockedReason)
        assertFalse(s.gaveUp)
    }

    @Test fun markNoRouteSinceDoesNotOverwrite() = runTest {
        val r = repo()
        r.markNoRouteSince(clock.now())
        clock.advanceBy(4000)
        r.markNoRouteSince(clock.now())
        assertEquals(1000L, r.noRouteSince())
    }

    @Test fun resetGiveUpClearsBoth() = runTest {
        val r = repo()
        r.markNoRouteSince(5); r.markGaveUp()
        r.resetGiveUp()
        assertNull(r.noRouteSince())
        assertFalse(r.status.first().gaveUp)
        r.markNoRouteSince(7)
        assertEquals(7L, r.noRouteSince())
    }

    @Test fun markGaveUpLeavesNoRouteSince() = runTest {
        val r = repo()
        r.markNoRouteSince(5); r.markGaveUp()
        assertEquals(5L, r.noRouteSince())
        assertTrue(r.status.first().gaveUp)
    }

    @Test fun setBlockedEmitsEachReason() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        for (reason in BlockedReason.entries.reversed()) {
            r.setBlocked(reason)
            seen.awaitLast { it.blockedReason == reason }
        }
    }

    @Test fun retryStreakRoundTrips() = runTest {
        val r = repo()
        r.setRetryStreak(4)
        assertEquals(4, r.retryStreak())
    }

    @Test fun lastConnectionStartsNotYet() = runTest {
        assertEquals(ConnectionResult.NotYet, repo().status.first().lastConnection)
    }

    @Test fun setConnectionEmitsConnectedThenFailed() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        r.setConnection(ConnectionResult.Connected("lan"))
        seen.awaitLast { it.lastConnection == ConnectionResult.Connected("lan") }
        r.setConnection(ConnectionResult.Failed)
        seen.awaitLast { it.lastConnection == ConnectionResult.Failed }
    }

    @Test fun lastConnectionIsNotPersisted() = runTest {
        repo().setConnection(ConnectionResult.Connected("lan"))
        val fresh = repo(stores.reopenStatusStore())
        assertEquals(ConnectionResult.NotYet, fresh.status.first().lastConnection)
    }

    @Test fun setProgressEmitsProgressAndViewNotStatus() = runTest {
        val r = repo()
        val upload = CurrentUpload(1, "a.mp4", "lan")
        val statusSeen = collecting(r.status)
        val progressSeen = collecting(r.progress)
        val viewSeen = collecting(r.view)
        r.setUploading(upload)
        statusSeen.awaitLast { it.currentUpload == upload }
        val before = synchronized(statusSeen) { statusSeen.size }
        r.setProgress(500, 1000)
        progressSeen.awaitLatest(Progress(500, 1000))
        val view = viewSeen.awaitLast { it.progress != null }
        assertEquals(50, view.progress!!.percent)
        assertEquals(synchronized(statusSeen) { statusSeen.last() }, view.snapshot)
        settle()
        assertEquals(before, synchronized(statusSeen) { statusSeen.size })
    }

    @Test fun setUploadingResetsProgress() = runTest {
        val r = repo()
        val progressSeen = collecting(r.progress)
        r.setUploading(CurrentUpload(1, "a.mp4", "lan"))
        r.setProgress(1, 2)
        progressSeen.awaitLatest(Progress(1, 2))
        r.setUploading(CurrentUpload(2, "b.mp4", "lan"))
        progressSeen.awaitLatest(null)
    }

    @Test fun clearUploadingClearsUploadAndProgress() = runTest {
        val r = repo()
        val statusSeen = collecting(r.status)
        val progressSeen = collecting(r.progress)
        val upload = CurrentUpload(1, "a.mp4", "lan")
        r.setUploading(upload)
        r.setProgress(1, 2)
        statusSeen.awaitLast { it.currentUpload == upload }
        progressSeen.awaitLatest(Progress(1, 2))
        r.clearUploading()
        statusSeen.awaitLast { it.currentUpload == null }
        progressSeen.awaitLatest(null)
    }

    @Test fun sessionInsertAndCloseEmitModeOn() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        val id = stores.sessionDao.insert(Session(project = "ep3", startedAt = 42, endedAt = null))
        val on = seen.awaitLast { it.modeOn }
        assertEquals(42L, on.sessionStartMillis)
        assertEquals("ep3", on.project)
        stores.sessionDao.close(id, 99)
        val off = seen.awaitLast { !it.modeOn }
        assertEquals(0, off.sessionTaggedCount)
        assertNull(off.sessionStartMillis)
    }

    @Test fun sessionTaggedCountFollowsCountInSession() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        val id = stores.sessionDao.insert(Session(project = "ep3", startedAt = 1, endedAt = null))
        seen.awaitLast { it.modeOn }
        stores.taggedItemDao.insertIgnore(item(1, session = id))
        stores.taggedItemDao.insertIgnore(item(2, session = id))
        seen.awaitLast { it.sessionTaggedCount == 2 }
        stores.taggedItemDao.insertIgnore(item(3, session = id + 100))
        settle()
        assertEquals(2, synchronized(seen) { seen.last() }.sessionTaggedCount)
    }

    @Test fun projectChangeWithNoSessionEmits() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        stores.settingsRepository.setCurrentProject(ProjectName.parse("ep4"))
        seen.awaitLast { it.project == "ep4" }
    }

    @Test fun activeSessionProjectWinsOverCurrentProject() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        stores.settingsRepository.setCurrentProject(ProjectName.parse("ep4"))
        seen.awaitLast { it.project == "ep4" }
        stores.sessionDao.insert(Session(project = "ep3", startedAt = 1, endedAt = null))
        seen.awaitLast { it.modeOn }
        assertEquals("ep3", synchronized(seen) { seen.last() }.project)
    }

    @Test fun syncStateChangeEmits() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        seen.awaitLast { it.syncRunState == SyncRunState.NONE }
        sync.set(SyncRunState.RUNNING)
        seen.awaitLast { it.syncRunState == SyncRunState.RUNNING }
    }

    @Test fun pendingAndFailedFollowDaoCounts() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        val dao = stores.taggedItemDao
        dao.insertIgnore(item(1, ItemState.QUEUED))
        dao.insertIgnore(item(2, ItemState.UPLOADING))
        dao.insertIgnore(item(3, ItemState.FAILED, attempts = 4))
        dao.insertIgnore(item(4, ItemState.FAILED, attempts = 5))
        seen.awaitLast { it.pendingCount == 3 && it.failedCount == 1 }
        val three = dao.byMediaStoreId(3)!!
        dao.markFailedAttempt(three.id, 5, "x")
        seen.awaitLast { it.pendingCount == 2 && it.failedCount == 2 }
    }

    @Test fun retryStreakWriteDoesNotEmitStatus() = runTest {
        val r = repo()
        val seen = collecting(r.status)
        seen.awaitLast { true }
        val before = synchronized(seen) { seen.size }
        r.setRetryStreak(2)
        settle()
        assertEquals(before, synchronized(seen) { seen.size })
    }
}
