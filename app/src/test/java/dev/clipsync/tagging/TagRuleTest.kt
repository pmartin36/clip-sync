package dev.clipsync.tagging

import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagRuleTest {
    private fun media(id: Long = 1, mime: String = "video/mp4") =
        MediaItem(id, "content://m/$id", "c$id.mp4", 123, 4_000, mime, 777L, true)

    @Test fun videoAcceptedWithPhotosOff() { assertTrue(TagRule.accepts(media(), false, emptySet())) }
    @Test fun videoAcceptedWithPhotosOn() { assertTrue(TagRule.accepts(media(), true, emptySet())) }
    @Test fun photoRejectedWithPhotosOff() { assertFalse(TagRule.accepts(media(mime = "image/jpeg"), false, emptySet())) }
    @Test fun photoAcceptedWithPhotosOn() { assertTrue(TagRule.accepts(media(mime = "image/jpeg"), true, emptySet())) }
    @Test fun otherMimeRejected() { assertFalse(TagRule.accepts(media(mime = "audio/mpeg"), true, emptySet())) }
    @Test fun excludedVideoRejected() { assertFalse(TagRule.accepts(media(id = 9), false, setOf(9L))) }

    private fun w(start: Long, end: Long?, now: Long = 99_000, deadline: Long? = null) =
        TagRule.window(Session(1, "p", start, end), now, deadline)

    @Test fun floorToSecondKeepsWholeSeconds() { assertEquals(10_000L, TagRule.floorToSecond(10_000)) }
    @Test fun floorToSecondTruncatesMillis() { assertEquals(10_000L, TagRule.floorToSecond(10_999)) }
    @Test fun floorToSecondFloorsNegatives() { assertEquals(-1_000L, TagRule.floorToSecond(-1)) }

    @Test fun startIsFlooredToItsSecond() {
        val win = w(10_500, 20_700)
        assertEquals(10_000L, win.fromMillis)
        assertTrue(10_000L in win)
    }

    @Test fun closedEndExcludesItsOwnSecond() {
        val win = w(10_500, 20_700)
        assertEquals(19_999L, win.toMillis)
        assertTrue(19_000L in win)
        assertFalse(20_000L in win)
    }

    @Test fun closedWindowIgnoresNowAndDeadline() {
        assertEquals(19_999L, w(10_500, 20_700, now = 15_000, deadline = 12_000).toMillis)
    }

    @Test fun switchSecondBelongsToNewSessionOnly() {
        val old = w(10_500, 15_400)
        val new = w(15_400, null, now = 30_000)
        assertTrue(15_000L in new); assertFalse(15_000L in old)
        assertTrue(14_000L in old); assertFalse(14_000L in new)
    }

    @Test fun openWithoutDeadlineEndsAtNow() {
        val win = w(10_500, null, now = 30_700)
        assertEquals(30_700L, win.toMillis)
        assertTrue(30_000L in win)
    }

    @Test fun openWithLaterSecondDeadlineEndsAtNow() {
        assertEquals(30_700L, w(10_500, null, now = 30_700, deadline = 50_200).toMillis)
    }

    @Test fun openWithDeadlineInSameSecondAsNowExcludesThatSecond() {
        val win = w(10_500, null, now = 30_200, deadline = 30_800)
        assertEquals(29_999L, win.toMillis)
        assertFalse(30_000L in win)
    }

    @Test fun openWithPassedDeadlineEndsBeforeDeadlineSecond() {
        val win = w(10_500, null, now = 90_000, deadline = 40_600)
        assertEquals(39_999L, win.toMillis)
        assertFalse(40_000L in win); assertTrue(39_000L in win)
    }

    @Test fun sessionInsideOneSecondIsEmpty() {
        val win = w(10_200, 10_800)
        assertTrue(win.isEmpty)
        assertFalse(10_000L in win)
    }

    @Test fun queuedItemCopiesMediaFields() {
        val m = media(id = 5)
        val t = queuedItem(m, "ep3", 42L)
        assertEquals(5L, t.mediaStoreId); assertEquals(m.contentUri, t.contentUri)
        assertEquals(m.displayName, t.displayName); assertEquals(m.sizeBytes, t.sizeBytes)
        assertEquals(m.dateAddedMillis, t.dateAddedMillis); assertEquals(m.mimeType, t.mimeType)
        assertEquals(m.durationMs, t.durationMs)
        assertEquals("ep3", t.project); assertEquals(42L, t.sessionId)
    }

    @Test fun queuedItemRecordsWhetherTheSourceWasStillPending() {
        assertTrue(queuedItem(media().copy(isPending = true), "ep3", null).sourcePending)
        assertFalse(queuedItem(media().copy(isPending = false), "ep3", null).sourcePending)
    }

    @Test fun queuedItemStartsQueuedAndClean() {
        val t = queuedItem(media(), "ep3", null)
        assertEquals(ItemState.QUEUED, t.state)
        assertEquals(0L, t.bytesUploaded); assertEquals(0, t.attempts)
        assertNull(t.sessionId); assertNull(t.lastError); assertNull(t.uploadedAt); assertNull(t.routeUsed)
    }
}
