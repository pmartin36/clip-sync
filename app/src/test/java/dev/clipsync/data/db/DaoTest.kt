package dev.clipsync.data.db

import dev.clipsync.testing.TestStores
import dev.clipsync.testing.awaitLatest
import dev.clipsync.testing.collecting
import java.lang.reflect.Modifier
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {
    @get:Rule val stores = TestStores()
    private val items get() = stores.taggedItemDao
    private val sessions get() = stores.sessionDao
    private val cache get() = stores.projectCacheDao

    private fun item(
        msId: Long, date: Long = msId, state: ItemState = ItemState.QUEUED, session: Long? = null,
        project: String = "p", attempts: Int = 0, bytes: Long = 0,
    ) = TaggedItem(
        mediaStoreId = msId, contentUri = "content://m/$msId", displayName = "n$msId.mp4", sizeBytes = 100,
        dateAddedMillis = date, mimeType = "video/mp4", durationMs = null, project = project, sessionId = session,
        state = state, bytesUploaded = bytes, attempts = attempts, lastError = null, uploadedAt = null, routeUsed = null,
    )

    /** Inserts and returns the stored row (with its generated id). */
    private suspend fun put(i: TaggedItem): TaggedItem {
        items.insertIgnore(i)
        return items.byMediaStoreId(i.mediaStoreId)!!
    }

    // TaggedItemDao

    @Test fun insertIgnoreDuplicateMediaStoreIdKeepsOneRowAndReturnsMinusOne() = runTest {
        assertTrue(items.insertIgnore(item(1)) > 0)
        assertEquals(-1L, items.insertIgnore(item(1, project = "other")))
        assertEquals(1, items.byMediaStoreIds(listOf(1)).size)
        assertEquals("p", items.byMediaStoreId(1)!!.project)
    }

    @Test fun nextQueuedIsOldestQueuedSkippingOtherStates() = runTest {
        put(item(1, 10, ItemState.UPLOADING)); put(item(2, 20, ItemState.DONE)); put(item(3, 30, ItemState.FAILED))
        put(item(5, 50)); put(item(4, 40))
        assertEquals(4L, items.nextQueued()!!.mediaStoreId)
    }

    @Test fun nextQueuedNullWhenNoneQueued() = runTest {
        put(item(1, state = ItemState.DONE))
        assertNull(items.nextQueued())
    }

    @Test fun queuedOldestFirstOnlyQueuedAscending() = runTest {
        put(item(3, 30)); put(item(1, 10)); put(item(2, 20, ItemState.DONE)); put(item(4, 40, ItemState.UPLOADING)); put(item(5, 25))
        assertEquals(listOf(1L, 5L, 3L), items.queuedOldestFirst().map { it.mediaStoreId })
    }

    @Test fun resetUploadingToQueuedChangesOnlyUploadingAndReturnsCount() = runTest {
        val u1 = put(item(1, state = ItemState.UPLOADING, bytes = 55)); put(item(2, state = ItemState.UPLOADING, bytes = 7))
        val done = put(item(3, state = ItemState.DONE)); val failed = put(item(4, state = ItemState.FAILED, attempts = 5))
        assertEquals(2, items.resetUploadingToQueued())
        assertEquals(u1.copy(state = ItemState.QUEUED), items.byId(u1.id))
        assertEquals(done, items.byId(done.id))
        assertEquals(failed, items.byId(failed.id))
        assertEquals(7L, items.byMediaStoreId(2)!!.bytesUploaded)
    }

    @Test fun markPhoneDeletedOnlyTouchesDoneItems() = runTest {
        val done = put(item(1, state = ItemState.DONE)); val queued = put(item(2))
        items.markPhoneDeleted(listOf(done.id, queued.id))
        assertTrue(items.byId(done.id)!!.phoneDeleted)
        assertFalse(items.byId(queued.id)!!.phoneDeleted)
    }

    @Test fun newestOverall() = runTest {
        put(item(1, 10)); put(item(2, 99, ItemState.DONE)); put(item(3, 50))
        assertEquals(2L, items.newest()!!.mediaStoreId)
    }

    @Test fun newestQueuedIgnoresNewerDone() = runTest {
        put(item(1, 10)); put(item(2, 99, ItemState.DONE)); put(item(3, 50))
        assertEquals(3L, items.newestQueued()!!.mediaStoreId)
    }

    @Test fun countInSessionEmitsSessionCount() = runTest {
        put(item(1, session = 1)); put(item(2, session = 1)); put(item(3, session = 2))
        assertEquals(2, items.countInSession(1).first())
    }

    @Test fun lastTagMillisInSessionMaxOrNull() = runTest {
        put(item(1, 10, session = 1)); put(item(2, 40, session = 1)); put(item(3, 90, session = 2))
        assertEquals(40L, items.lastTagMillisInSession(1))
        assertNull(items.lastTagMillisInSession(7))
    }

    @Test fun byIdAndByMediaStoreIdReturnRowOrNull() = runTest {
        val a = put(item(1))
        assertEquals(a, items.byId(a.id))
        assertEquals(a, items.byMediaStoreId(1))
        assertNull(items.byId(999)); assertNull(items.byMediaStoreId(999))
    }

    @Test fun byMediaStoreIdsReturnsExactlyMatching() = runTest {
        put(item(1)); put(item(2)); put(item(3))
        assertEquals(setOf(1L, 3L), items.byMediaStoreIds(listOf(1, 3, 99)).map { it.mediaStoreId }.toSet())
        assertEquals(emptyList<TaggedItem>(), items.byMediaStoreIds(emptyList()))
    }

    @Test fun byProjectEmitsProjectRowsAndReEmitsAfterInsert() = runTest {
        put(item(1, project = "a")); put(item(2, project = "b"))
        val seen = collecting(items.byProject("a"))
        seen.awaitLatest(listOf(items.byMediaStoreId(1)!!))
        val added = put(item(3, project = "a"))
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline && synchronized(seen) { seen.last().size } != 2) kotlinx.coroutines.delay(10)
        }
        assertEquals(setOf(1L, 3L), synchronized(seen) { seen.last() }.map { it.mediaStoreId }.toSet())
        assertTrue(synchronized(seen) { seen.last() }.contains(added))
    }

    @Test fun updateStateChangesOnlyState() = runTest {
        val a = put(item(1))
        items.updateState(a.id, ItemState.UPLOADING)
        assertEquals(a.copy(state = ItemState.UPLOADING), items.byId(a.id))
    }

    @Test fun updateProgressChangesOnlyBytesUploaded() = runTest {
        val a = put(item(1))
        items.updateProgress(a.id, 42)
        assertEquals(a.copy(bytesUploaded = 42), items.byId(a.id))
    }

    @Test fun updateSizeChangesOnlySizeBytes() = runTest {
        val a = put(item(1))
        items.updateSize(a.id, 4242)
        assertEquals(a.copy(sizeBytes = 4242), items.byId(a.id))
    }

    @Test fun deleteRemovesRow() = runTest {
        val a = put(item(1))
        items.delete(a.id)
        assertNull(items.byId(a.id))
    }

    @Test fun markFailedAttemptBelowLimitRequeues() = runTest {
        val a = put(item(1, state = ItemState.UPLOADING))
        items.markFailedAttempt(a.id, 4, "boom")
        assertEquals(a.copy(state = ItemState.QUEUED, attempts = 4, lastError = "boom"), items.byId(a.id))
    }

    @Test fun markFailedAttemptAtLimitFails() = runTest {
        val a = put(item(1, state = ItemState.UPLOADING))
        items.markFailedAttempt(a.id, 5, "boom")
        assertEquals(a.copy(state = ItemState.FAILED, attempts = 5, lastError = "boom"), items.byId(a.id))
    }

    @Test fun markDoneSetsExactlyItsFields() = runTest {
        val a = put(item(1, state = ItemState.UPLOADING, bytes = 9, attempts = 2))
        items.markDone(a.id, 1234, "lan")
        assertEquals(a.copy(state = ItemState.DONE, uploadedAt = 1234, routeUsed = "lan"), items.byId(a.id))
    }

    @Test fun resetAttemptsSetsExactlyItsFields() = runTest {
        val a = put(item(1, state = ItemState.FAILED, attempts = 5, bytes = 3))
        items.markFailedAttempt(a.id, 5, "x")
        items.resetAttempts(a.id)
        assertEquals(a.copy(state = ItemState.QUEUED, attempts = 0, lastError = null), items.byId(a.id))
    }

    @Test fun hasPendingTruthTable() = runTest {
        assertFalse(items.hasPending())
        put(item(1, state = ItemState.DONE)); assertFalse(items.hasPending())
        put(item(2, state = ItemState.FAILED, attempts = 5)); assertFalse(items.hasPending())
        put(item(3, state = ItemState.FAILED, attempts = 4)); assertTrue(items.hasPending())
    }

    @Test fun hasPendingTrueForQueued() = runTest { put(item(1)); assertTrue(items.hasPending()) }
    @Test fun hasPendingTrueForUploading() = runTest { put(item(1, state = ItemState.UPLOADING)); assertTrue(items.hasPending()) }

    @Test fun countByStateOmitsAbsentStates() = runTest {
        put(item(1)); put(item(2, state = ItemState.FAILED)); put(item(3, state = ItemState.FAILED))
        assertEquals(mapOf(ItemState.QUEUED to 1, ItemState.FAILED to 2), items.countByState().first())
    }

    @Test fun countPendingAndFailedFinalInitialValues() = runTest {
        put(item(1)); put(item(2, state = ItemState.UPLOADING)); put(item(3, state = ItemState.DONE))
        put(item(4, state = ItemState.FAILED, attempts = 4)); put(item(5, state = ItemState.FAILED, attempts = 5))
        assertEquals(3, items.countPending().first())
        assertEquals(1, items.countFailedFinal().first())
    }

    @Test fun countsUpdateAfterMarkFailedAttemptAndMarkDone() = runTest {
        val a = put(item(1, state = ItemState.UPLOADING))
        val pending = collecting(items.countPending())
        val failed = collecting(items.countFailedFinal())
        pending.awaitLatest(1); failed.awaitLatest(0)
        items.markFailedAttempt(a.id, 4, "e")
        pending.awaitLatest(1); failed.awaitLatest(0)
        items.markFailedAttempt(a.id, 5, "e")
        pending.awaitLatest(0); failed.awaitLatest(1)
        val b = put(item(2))
        pending.awaitLatest(1)
        items.markDone(b.id, 1, "lan")
        pending.awaitLatest(0)
    }

    // SessionDao

    @Test fun sessionInsertReturnsIdAndCloseSetsEndedAt() = runTest {
        val id = sessions.insert(Session(project = "p", startedAt = 1, endedAt = null))
        assertTrue(id > 0)
        sessions.close(id, 99)
        assertEquals(99L, sessions.all().single().endedAt)
    }

    @Test fun activeReturnsOpenSessionOnly() = runTest {
        sessions.insert(Session(project = "p", startedAt = 1, endedAt = 5))
        val open = sessions.insert(Session(project = "q", startedAt = 2, endedAt = null))
        assertEquals(open, sessions.active()!!.id)
        sessions.close(open, 9)
        assertNull(sessions.active())
    }

    @Test fun activeFlowReEmitsOnInsertAndClose() = runTest {
        val seen = collecting(sessions.activeFlow())
        seen.awaitLatest(null)
        val id = sessions.insert(Session(project = "p", startedAt = 1, endedAt = null))
        seen.awaitLatest(Session(id, "p", 1, null))
        sessions.close(id, 7)
        seen.awaitLatest(null)
    }

    @Test fun sessionByProjectFiltersAndAllReturnsEvery() = runTest {
        sessions.insert(Session(project = "a", startedAt = 1, endedAt = null))
        sessions.insert(Session(project = "b", startedAt = 2, endedAt = null))
        sessions.insert(Session(project = "a", startedAt = 3, endedAt = null))
        assertEquals(listOf("a", "a"), sessions.byProject("a").map { it.project })
        assertEquals(3, sessions.all().size)
    }

    // ExclusionDao

    @Test fun exclusionInsertContainsDelete() = runTest {
        val ex = stores.exclusionDao
        assertFalse(ex.contains(5))
        ex.insert(5); assertTrue(ex.contains(5))
        ex.delete(5); assertFalse(ex.contains(5))
    }

    @Test fun exclusionAllAndDoubleInsert() = runTest {
        val ex = stores.exclusionDao
        ex.insert(1); ex.insert(2); ex.insert(2)
        assertEquals(setOf(1L, 2L), ex.all().toSet())
    }

    // ProjectCacheDao

    private fun entry(name: String, pending: Boolean = false, files: Int = 0) =
        ProjectCacheEntry(name, files, 1, 1, pending)

    @Test fun upsertInsertsThenUpdates() = runTest {
        cache.upsert(entry("a", files = 1))
        cache.upsert(entry("a", files = 2))
        assertEquals(listOf(entry("a", files = 2)), cache.all().first())
    }

    @Test fun allReEmitsAfterUpsertAndReplaceAll() = runTest {
        val seen = collecting(cache.all())
        seen.awaitLatest(emptyList())
        cache.upsert(entry("a"))
        seen.awaitLatest(listOf(entry("a")))
        cache.replaceAll(listOf(entry("b")))
        seen.awaitLatest(listOf(entry("b")))
    }

    @Test fun replaceAllKeepsPendingAbsentRow() = runTest {
        cache.upsert(entry("keep", pending = true))
        cache.replaceAll(listOf(entry("x")))
        assertEquals(setOf("keep", "x"), cache.all().first().map { it.name }.toSet())
    }

    @Test fun replaceAllClearsPendingOnListedRow() = runTest {
        cache.upsert(entry("a", pending = true))
        cache.replaceAll(listOf(entry("a", pending = true, files = 3)))
        assertEquals(listOf(entry("a", pending = false, files = 3)), cache.all().first())
    }

    @Test fun replaceAllDeletesAbsentNonPendingRow() = runTest {
        cache.upsert(entry("gone")); cache.upsert(entry("stay"))
        cache.replaceAll(listOf(entry("stay")))
        assertEquals(listOf("stay"), cache.all().first().map { it.name })
    }

    @Test fun replaceAllEmptyKeepsOnlyPending() = runTest {
        cache.upsert(entry("gone")); cache.upsert(entry("keep", pending = true))
        cache.replaceAll(emptyList())
        assertEquals(listOf("keep"), cache.all().first().map { it.name })
    }

    @Test fun projectCachePublicSurfaceIsExactlyThree() {
        val names = ProjectCacheDao::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }.map { it.name }.toSet()
        assertEquals(setOf("replaceAll", "upsert", "all"), names)
    }
}
