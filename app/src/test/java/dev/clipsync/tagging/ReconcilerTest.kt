package dev.clipsync.tagging

import dev.clipsync.core.FakeClock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.TestStores
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val MIN = 60_000L
private const val S = 10_000_000L

@RunWith(RobolectricTestRunner::class)
class ReconcilerTest {
    @get:Rule val stores = TestStores()
    private val media = FakeMediaSource()
    private val clock = FakeClock(S + 10 * MIN)
    private fun reconciler() = Reconciler(
        stores.sessionDao, stores.taggedItemDao, stores.exclusionDao,
        stores.settingsRepository, media, clock,
    )

    private fun clip(id: Long, at: Long, mime: String = "video/mp4", pending: Boolean = false) =
        MediaItem(id, "content://m/$id", "c$id.mp4", 10, at, mime, 1L, pending)

    private suspend fun row(id: Long) = stores.taggedItemDao.byMediaStoreId(id)

    @Test fun videosInClosedWindowInsertedWithProjectAndSession() = runTest {
        val sid = stores.sessionDao.insert(Session(project = "ep3", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S + MIN), clip(2, S + 2 * MIN))
        assertEquals(2, reconciler().reconcile())
        val r = row(1)!!
        assertEquals("ep3", r.project); assertEquals(sid, r.sessionId); assertEquals(ItemState.QUEUED, r.state)
    }

    @Test fun twoSessionsSplitAndBoundaryGoesToLater() = runTest {
        val a = stores.sessionDao.insert(Session(project = "a", startedAt = S, endedAt = S + 5 * MIN))
        val b = stores.sessionDao.insert(Session(project = "b", startedAt = S + 5 * MIN, endedAt = S + 9 * MIN))
        media.add(clip(1, S + MIN), clip(2, S + 5 * MIN), clip(3, S + 7 * MIN))
        assertEquals(3, reconciler().reconcile())
        assertEquals(a, row(1)!!.sessionId); assertEquals(b, row(2)!!.sessionId); assertEquals(b, row(3)!!.sessionId)
        assertEquals("b", row(3)!!.project); assertEquals("b", row(2)!!.project)
    }

    @Test fun clipInStartSecondAfterStartIsTagged() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S + 500, endedAt = S + 5 * MIN))
        media.add(clip(1, S))
        assertEquals(1, reconciler().reconcile())
    }

    @Test fun midSecondSplitSendsSwitchSecondToLaterSession() = runTest {
        val a = stores.sessionDao.insert(Session(project = "a", startedAt = S, endedAt = S + 5 * MIN + 400))
        val b = stores.sessionDao.insert(Session(project = "b", startedAt = S + 5 * MIN + 400, endedAt = S + 9 * MIN))
        media.add(clip(1, S + 5 * MIN), clip(2, S + 5 * MIN - 1000))
        reconciler().reconcile()
        assertEquals(b, row(1)!!.sessionId); assertEquals("b", row(1)!!.project)
        assertEquals(a, row(2)!!.sessionId)
    }

    @Test fun clipInStopSecondIsNotTagged() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN + 400))
        media.add(clip(1, S + 5 * MIN))
        assertEquals(0, reconciler().reconcile())
        assertNull(row(1))
    }

    @Test fun queryBoundsAreSecondAligned() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S + 500, endedAt = S + 5 * MIN + 400))
        reconciler().reconcile()
        assertEquals(listOf(Triple(S, S + 5 * MIN - 1, false)), media.queries)
    }

    @Test fun emptyWindowQueriesNothing() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S + 200, endedAt = S + 800))
        media.add(clip(1, S))
        assertEquals(0, reconciler().reconcile())
        assertEquals(emptyList<Triple<Long, Long, Boolean>>(), media.queries)
    }

    @Test fun deadlineSecondClipDoesNotExtendDeadlineNorGetsTagged() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        val id = stores.sessionDao.insert(Session(project = "p", startedAt = S + 250, endedAt = null))
        val s = stores.sessionDao.all().single { it.id == id }
        clock.nowMillis = S + 100 * MIN
        media.add(clip(1, S + 30 * MIN))
        assertEquals(S + 30 * MIN + 250, reconciler().autoOffDeadline(s))
        assertEquals(0, reconciler().reconcile())
        assertNull(row(1))
    }

    @Test fun deadlineSecondClipNotTaggedWhileStillOpen() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S + 250, endedAt = null))
        clock.nowMillis = S + 30 * MIN + 100
        media.add(clip(1, S + 30 * MIN))
        assertEquals(0, reconciler().reconcile())
        assertNull(row(1))
    }

    @Test fun photosOnlyWithTagPhotosOn() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S + MIN, mime = "image/jpeg"))
        assertEquals(0, reconciler().reconcile())
        stores.settingsRepository.setTagPhotos(true)
        assertEquals(1, reconciler().reconcile())
    }

    @Test fun outsideWindowNotInserted() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S - 1), clip(2, S + 5 * MIN + 1))
        assertEquals(0, reconciler().reconcile())
    }

    @Test fun excludedNotInserted() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S + MIN))
        stores.exclusionDao.insert(1)
        assertEquals(0, reconciler().reconcile())
        assertNull(row(1))
    }

    @Test fun openWindowExtendsToNowInclusive() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        media.add(clip(1, clock.now()), clip(2, clock.now() + 1))
        reconciler().reconcile()
        assertNotNull(row(1)); assertNull(row(2))
    }

    @Test fun unenforcedPassedDeadlineStopsTagging() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        clock.nowMillis = S + 100 * MIN
        media.add(clip(1, S + 29 * MIN), clip(2, S + 60 * MIN))
        reconciler().reconcile()
        assertNotNull(row(1)); assertNull(row(2))
    }

    @Test fun secondReconcileInsertsNothing() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S + MIN))
        assertEquals(1, reconciler().reconcile())
        assertEquals(0, reconciler().reconcile())
    }

    @Test fun manualRowIsNotDuplicatedNorReassigned() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        val m = clip(1, S + MIN)
        stores.taggedItemDao.insertIgnore(queuedItem(m, "other", null))
        media.add(m)
        assertEquals(0, reconciler().reconcile())
        assertNull(row(1)!!.sessionId); assertEquals("other", row(1)!!.project)
    }

    @Test fun pendingItemInsertedQueued() = runTest {
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = S + 5 * MIN))
        media.add(clip(1, S + MIN, pending = true))
        reconciler().reconcile()
        assertEquals(ItemState.QUEUED, row(1)!!.state)
    }

    private suspend fun openSession(): Session {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        val id = stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        return stores.sessionDao.all().single { it.id == id }
    }

    @Test fun deadlineFromDbRowOnly() = runTest {
        val s = openSession()
        stores.taggedItemDao.insertIgnore(queuedItem(clip(1, S + 10 * MIN), "p", s.id))
        assertEquals(S + 40 * MIN, reconciler().autoOffDeadline(s))
    }

    @Test fun deadlineExtendedByUntaggedInWindowClip() = runTest {
        val s = openSession()
        stores.taggedItemDao.insertIgnore(queuedItem(clip(1, S + 10 * MIN), "p", s.id))
        media.add(clip(2, S + 20 * MIN))
        assertEquals(S + 50 * MIN, reconciler().autoOffDeadline(s))
    }

    @Test fun deadlineNotExtendedByExcludedPhotoOrOtherSessionClip() = runTest {
        val s = openSession()
        stores.taggedItemDao.insertIgnore(queuedItem(clip(1, S + 10 * MIN), "p", s.id))
        stores.taggedItemDao.insertIgnore(queuedItem(clip(4, S + 25 * MIN), "other", 99L))
        stores.exclusionDao.insert(2)
        media.add(clip(2, S + 20 * MIN), clip(3, S + 22 * MIN, mime = "image/jpeg"), clip(4, S + 25 * MIN))
        assertEquals(S + 40 * MIN, reconciler().autoOffDeadline(s))
    }

    @Test fun deadlineNullForNeverAndWritesNothing() = runTest {
        val s = openSession()
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.NEVER)
        media.add(clip(1, S + MIN))
        assertNull(reconciler().autoOffDeadline(s))
        assertNull(row(1))
    }

    @Test fun deadlineComputationInsertsNothing() = runTest {
        val s = openSession()
        media.add(clip(1, S + MIN))
        reconciler().autoOffDeadline(s)
        assertNull(row(1))
    }
}
