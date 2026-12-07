package dev.clipsync.testing

import dev.clipsync.core.FakeClock
import dev.clipsync.status.SyncRunState
import dev.clipsync.tagging.MediaItem
import dev.clipsync.testing.FakeUploadScheduler.Call
import java.io.FileNotFoundException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakesTest {
    private fun media(id: Long, date: Long, mime: String = "video/mp4") =
        MediaItem(id, "content://m/$id", "n$id", 10, date, mime, null, false)

    @Test fun clockStartsAtGivenValue() = assertEquals(42L, FakeClock(42).now())

    @Test fun clockAdvancesAndAccumulates() {
        val c = FakeClock(100)
        c.advanceBy(1500)
        assertEquals(1600L, c.now())
        c.advanceBy(400)
        assertEquals(2000L, c.now())
    }

    @Test fun schedulerRecordsCallsInOrder() {
        val s = FakeUploadScheduler()
        s.requestUpload(); s.syncNow(); s.requiredNetworkChanged(); s.stopSync(); s.syncNow()
        assertEquals(listOf(Call.REQUEST_UPLOAD, Call.SYNC_NOW, Call.REQUIRED_NETWORK_CHANGED, Call.STOP_SYNC, Call.SYNC_NOW), s.calls)
        assertEquals(2, s.count(Call.SYNC_NOW))
        assertEquals(1, s.count(Call.STOP_SYNC))
    }

    @Test fun syncStateSourceEmitsInitialThenSet() = runTest {
        val s = FakeSyncStateSource(SyncRunState.WAITING)
        assertEquals(SyncRunState.WAITING, s.state.first())
        s.set(SyncRunState.RUNNING)
        assertEquals(SyncRunState.RUNNING, s.state.first())
    }

    @Test fun networkStateReflectsConfigAndChanges() {
        val n = FakeNetworkState(connected = true, metered = false)
        assertTrue(n.isConnected()); assertFalse(n.isMetered())
        n.connected = false; n.metered = true
        assertFalse(n.isConnected()); assertTrue(n.isMetered())
    }

    @Test fun mediaSourceRangeIsInclusiveAtBothEnds() {
        val m = FakeMediaSource()
        m.add(media(1, 99), media(2, 100), media(3, 150), media(4, 200), media(5, 201))
        assertEquals(listOf(2L, 3L, 4L), m.query(100, 200, false).map { it.mediaStoreId })
    }

    @Test fun mediaSourceExcludesImagesUnlessIncludePhotos() {
        val m = FakeMediaSource()
        m.add(media(1, 100), media(2, 101, "image/jpeg"))
        assertEquals(listOf(1L), m.query(0, 500, false).map { it.mediaStoreId })
        assertEquals(listOf(1L, 2L), m.query(0, 500, true).map { it.mediaStoreId })
    }

    @Test fun mediaSourceRecordsQueriesAndSupportsRemove() {
        val m = FakeMediaSource()
        m.add(media(1, 100))
        m.query(0, 500, true)
        m.remove(1)
        assertEquals(listOf(Triple(0L, 500L, true)), m.queries)
        assertTrue(m.query(0, 500, true).isEmpty())
    }

    @Test fun sourceReaderSizeAndOffsetOpen() {
        val r = FakeSourceReader()
        r.put("u", byteArrayOf(0, 1, 2, 3, 4, 5))
        assertEquals(6L, r.size("u"))
        assertArrayEquals(byteArrayOf(3, 4, 5), r.open("u", 3).use { it.readBytes() })
        assertEquals(listOf("u" to 3L), r.opens)
    }

    @Test fun sourceReaderBytesReadCountsOnlyWhatWasRead() {
        val r = FakeSourceReader()
        r.put("u", ByteArray(100))
        r.open("u", 0).use { it.read(ByteArray(10)) }
        assertEquals(10L, r.bytesRead)
    }

    @Test fun sourceReaderPendingFlips() {
        val r = FakeSourceReader()
        r.put("u", ByteArray(1), pending = true)
        assertTrue(r.isPending("u"))
        r.setPending("u", false)
        assertFalse(r.isPending("u"))
    }

    @Test fun sourceReaderUnknownUriThrowsFileNotFound() {
        val r = FakeSourceReader()
        try { r.size("nope"); fail("expected FileNotFoundException") } catch (_: FileNotFoundException) {}
    }

    @Test fun recordingLoggerRecordsEventsAndLines() {
        val l = RecordingUploadLogger()
        l.start(7, 1000, 200); l.done(7, 1000, 1234)
        assertEquals(listOf(RecordingUploadLogger.Event.Start(7, 1000, 200), RecordingUploadLogger.Event.Done(7, 1000, 1234)), l.events)
        assertEquals(listOf("UPLOAD_START 7 1000 offset=200", "UPLOAD_DONE 7 1000 1234"), l.lines)
    }

    @Test fun fakeMediaSourceAllHonoursBothFlags() {
        val f = FakeMediaSource()
        f.add(media(1, 100), media(2, 200, "image/jpeg"))
        assertEquals(listOf(1L), f.all(true, false).map { it.mediaStoreId })
        assertEquals(listOf(2L), f.all(false, true).map { it.mediaStoreId })
        assertEquals(listOf(2L, 1L), f.all(true, true).map { it.mediaStoreId })
        assertEquals(emptyList<MediaItem>(), f.all(false, false))
    }

    @Test fun fakeMediaSourceAllOrdersNewestFirstThenHigherId() {
        val f = FakeMediaSource()
        f.add(media(1, 100), media(3, 300), media(2, 300))
        assertEquals(listOf(3L, 2L, 1L), f.all(true, false).map { it.mediaStoreId })
    }

    @Test fun fakeMediaSourceAllRecordsCalls() {
        val f = FakeMediaSource()
        f.all(true, false)
        f.all(true, true)
        assertEquals(listOf(true to false, true to true), f.allCalls)
    }
}
