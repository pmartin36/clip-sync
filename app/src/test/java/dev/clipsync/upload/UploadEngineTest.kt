package dev.clipsync.upload

import dev.clipsync.data.db.ItemState
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.testing.RecordingUploadLogger.Event
import dev.clipsync.testing.TestStores
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
class UploadEngineTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    private val dao get() = stores.taggedItemDao

    @Test fun queuedItemEndsDoneWithIdenticalRemoteBytes() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        val id = f.enqueue("a.mp4", data)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        val row = dao.byId(id)!!
        assertEquals(ItemState.DONE, row.state)
        assertEquals(10_000L, row.uploadedAt)
        assertEquals("lan", row.routeUsed)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun progressGrowsPerChunkAndEndsAtSize() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000))
        f.engine().run(f.network) { false }
        val written = f.dao.progress.filter { it > 0 }
        assertEquals(listOf(4096L, 8192L, 10_000L), written)
        assertEquals(10_000L, dao.byId(id)!!.bytesUploaded)
    }

    @Test fun progressCarriesBytesAndTotal() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(10_000))
        val seen = mutableListOf<dev.clipsync.status.Progress?>()
        f.dao.onById = { seen.add(f.status.progress.first()) }
        f.engine().run(f.network) { false }
        assertTrue(seen.isNotEmpty())
        assertEquals(dev.clipsync.status.Progress(4096, 10_000), seen.first())
    }

    @Test fun partialPartIsResumedFromItsSize() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        val id = f.enqueue("a.mp4", data)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4.part"), data.copyOf(8192))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertEquals(10_000L - 8192, f.fake.bytesRead)
        assertEquals(listOf(f.uri(1) to 8192L), f.fake.opens)
        assertEquals(listOf<Event>(Event.Start(id, 10_000, 8192), Event.Done(id, 10_000, 0)), f.logger.events)
    }

    @Test fun partLargerThanSourceIsDiscarded() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        f.enqueue("a.mp4", data)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4.part"), f.bytes(20_000, seed = 9))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertEquals(listOf(f.uri(1) to 0L), f.fake.opens)
    }

    @Test fun existingFinalOfEqualSizeMarksDoneWithoutReading() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        val id = f.enqueue("a.mp4", data)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4"), f.bytes(10_000, seed = 5))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(ItemState.DONE, dao.byId(id)!!.state)
        assertEquals(0L, f.fake.bytesRead)
        assertTrue(f.fake.opens.isEmpty())
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun existingFinalOfDifferentSizeIsReplaced() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        f.enqueue("a.mp4", data)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4"), f.bytes(50, seed = 5))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
    }

    @Test fun twoItemsUploadOldestFirst() = runTest {
        f.configure()
        val newer = f.enqueue("new.mp4", f.bytes(5000, 2), mediaId = 1, dateAdded = 200)
        val older = f.enqueue("old.mp4", f.bytes(5000, 3), mediaId = 2, dateAdded = 100)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(listOf("done:$older", "done:$newer"), f.dao.events.filter { it.startsWith("done:") })
    }

    @Test fun doneLogCarriesIdBytesAndClockDelta() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(6000))
        f.engine().run(f.network) { false }
        assertEquals(Event.Done(id, 6000, 0), f.logger.events.last())
    }

    @Test fun staleUploadingRowIsResetAndResumesToDone() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        val id = f.enqueue("a.mp4", data, state = ItemState.UPLOADING)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4.part"), data.copyOf(4096))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(ItemState.DONE, dao.byId(id)!!.state)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertEquals(listOf(f.uri(1) to 4096L), f.fake.opens)
    }

    @Test fun transferFailureCountsAttemptAndKeepsPart() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000))
        val result = f.engine(reader = FailingSourceReader(f.source, 4096)).run(f.network) { false }
        assertEquals(RunResult.FAILED_ATTEMPT, result)
        val row = dao.byId(id)!!
        assertEquals(1, row.attempts)
        assertEquals(ItemState.QUEUED, row.state)
        assertTrue(row.lastError!!.startsWith("transfer failed: "))
        assertTrue(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
    }

    @Test fun fiveFailedAttemptsEndFailed() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000))
        repeat(5) { assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, 100)).run(f.network) { false }) }
        val row = dao.byId(id)!!
        assertEquals(ItemState.FAILED, row.state)
        assertEquals(5, row.attempts)
    }

    @Test fun invalidProjectNameFailsOneAttemptWithoutRemoteWrites() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(100), project = "a/b")
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine().run(f.network) { false })
        val row = dao.byId(id)!!
        assertEquals(1, row.attempts)
        assertEquals("invalid project name", row.lastError)
        assertFalse(Files.exists(f.server.homePath().resolve("Videos")))
    }

    @Test fun largeSourceRereadsRowEveryChunkAndOnceBeforeRename() = runTest {
        f.configure()
        val size = 20 * 1024 * 1024
        f.enqueue("big.mp4", f.bytes(size))
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = UploadEngine.DEFAULT_CHUNK_BYTES).run(f.network) { false })
        assertTrue("byId calls ${f.dao.byIdCalls.get()}", f.dao.byIdCalls.get() >= 5)
        val ev = f.dao.events
        val lastProgress = ev.indexOf("progress:$size")
        val done = ev.indexOfFirst { it.startsWith("done:") }
        assertEquals(1, ev.subList(lastProgress + 1, done).count { it == "byId" })
    }

    @Test fun noRouteLeavesItemsQueuedAndPersistsState() = runTest {
        f.configure(username = "bob")
        val id = f.enqueue("a.mp4", f.bytes(100))
        assertEquals(RunResult.NO_ROUTE, f.engine().run(f.network) { false })
        assertEquals(ItemState.QUEUED, dao.byId(id)!!.state)
        val snap = f.status.status.first()
        assertEquals(BlockedReason.NO_ROUTE, snap.blockedReason)
        assertEquals(ConnectionResult.Failed, snap.lastConnection)
        assertEquals(10_000L, f.status.noRouteSince())
    }

    @Test fun hostKeyChangedStopsAndPersists() = runTest {
        f.configure()
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        val id = f.enqueue("a.mp4", f.bytes(100))
        assertEquals(RunResult.HOST_KEY_CHANGED, f.engine().run(f.network) { false })
        assertEquals(BlockedReason.HOST_KEY_CHANGED, f.status.status.first().blockedReason)
        assertEquals(ItemState.QUEUED, dao.byId(id)!!.state)
        assertFalse(Files.exists(f.server.homePath().resolve("Videos")))
    }

    @Test fun successfulConnectionClearsBlockedStreakAndGiveUp() = runTest {
        f.configure()
        f.status.setBlocked(BlockedReason.NO_ROUTE)
        f.status.setRetryStreak(3)
        f.status.markNoRouteSince(1)
        f.status.markGaveUp()
        f.enqueue("a.mp4", f.bytes(100))
        f.engine().run(f.network) { false }
        val snap = f.status.status.first()
        assertEquals(BlockedReason.NONE, snap.blockedReason)
        assertEquals(0, f.status.retryStreak())
        assertNull(f.status.noRouteSince())
        assertFalse(snap.gaveUp)
        assertEquals(ConnectionResult.Connected("lan"), snap.lastConnection)
    }

    @Test fun uploadNowActiveClearedWhenNothingPending() = runTest {
        f.configure()
        stores.settingsRepository.setUploadNowActive(true)
        f.enqueue("a.mp4", f.bytes(100))
        f.engine().run(f.network) { false }
        assertFalse(stores.settingsRepository.current().uploadNowActive)
    }

    @Test fun uploadNowActiveKeptWhileItemStillPending() = runTest {
        f.configure()
        stores.settingsRepository.setUploadNowActive(true)
        f.enqueue("a.mp4", f.bytes(10_000))
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, 100)).run(f.network) { false })
        assertTrue(stores.settingsRepository.current().uploadNowActive)
    }

    @Test fun oneSessionServesAllItems() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(100, 1)); f.enqueue("b.mp4", f.bytes(100, 2)); f.enqueue("c.mp4", f.bytes(100, 3))
        f.engine().run(f.network) { false }
        assertEquals(1, f.server.sessionsOpened)
    }

    private suspend fun assertDeletedAndBUploaded(a: Long, b: Long, bData: ByteArray) {
        val rowA = dao.byId(a)!!
        assertEquals(ItemState.FAILED, rowA.state)
        assertEquals(5, rowA.attempts)
        assertEquals("source deleted from phone", rowA.lastError)
        assertEquals(ItemState.DONE, dao.byId(b)!!.state)
        assertArrayEquals(bData, Files.readAllBytes(f.remote("ep1", "b.mp4")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
    }

    @Test fun failedItemDoesNotStopLaterItemsInTheRun() = runTest {
        f.configure()
        val bData = f.bytes(6000, 2)
        val a = f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100)
        val b = f.enqueue("b.mp4", bData, mediaId = 2, dateAdded = 200)
        val reader = FailingSourceReader(f.source, 100, setOf(f.uri(1)))
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = reader).run(f.network) { false })
        assertEquals(ItemState.DONE, dao.byId(b)!!.state)
        assertArrayEquals(bData, Files.readAllBytes(f.remote("ep1", "b.mp4")))
        val rowA = dao.byId(a)!!
        assertEquals(ItemState.QUEUED, rowA.state)
        assertEquals(1, rowA.attempts)
        assertTrue(rowA.lastError!!.startsWith("transfer failed: "))
    }

    @Test fun failedItemIsAttemptedOncePerRun() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100)
        f.enqueue("b.mp4", f.bytes(6000, 2), mediaId = 2, dateAdded = 200)
        f.engine(reader = FailingSourceReader(f.source, 100, setOf(f.uri(1)))).run(f.network) { false }
        assertEquals(1, f.fake.opens.count { it.first == f.uri(1) })
    }

    @Test fun lastFailureEndsRunWithoutPendingWait() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(10_000))
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, 100)).run(f.network) { false })
        assertTrue(f.delays.isEmpty())
    }

    @Test fun failureThenNeverClearingPendingItemEndsFailedAttempt() = runTest {
        f.configure()
        val a = f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100)
        f.enqueue("b.mp4", f.bytes(6000, 2), mediaId = 2, dateAdded = 200, pending = true)
        val reader = FailingSourceReader(f.source, 100, setOf(f.uri(1)))
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = reader).run(f.network) { false })
        assertEquals(1, dao.byId(a)!!.attempts)
        assertEquals(24, f.delays.size)
    }

    @Test fun deletedSourceRowFailsAtOnceAndLaterItemUploads() = runTest {
        f.configure()
        val bData = f.bytes(6000, 2)
        val a = f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100, present = false)
        val b = f.enqueue("b.mp4", bData, mediaId = 2, dateAdded = 200)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertDeletedAndBUploaded(a, b, bData)
    }

    @Test fun sourceOpenFileNotFoundFailsAtOnceAndLeavesNoPart() = runTest {
        f.configure()
        val bData = f.bytes(6000, 2)
        val a = f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100)
        val b = f.enqueue("b.mp4", bData, mediaId = 2, dateAdded = 200)
        f.engine(reader = FileGoneSourceReader(f.source, setOf(f.uri(1)))).run(f.network) { false }
        assertDeletedAndBUploaded(a, b, bData)
    }

    @Test fun deletedSourceRemovesPartLeftByEarlierAttempt() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(10_000), present = false)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4.part"), f.bytes(100, 4))
        f.engine().run(f.network) { false }
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun resetDeletedItemFailsTheSameWayOnNextRun() = runTest {
        f.configure()
        val a = f.enqueue("a.mp4", f.bytes(10_000), present = false)
        f.engine().run(f.network) { false }
        dao.resetAttempts(a)
        f.engine().run(f.network) { false }
        val row = dao.byId(a)!!
        assertEquals(ItemState.FAILED, row.state)
        assertEquals(5, row.attempts)
        assertEquals("source deleted from phone", row.lastError)
    }

    @Test fun rowTaggedWhilePendingUploadsUnderItsFinishedName() = runTest {
        f.configure()
        val data = f.bytes(10_000)
        val a = f.enqueue("_PXL_abc.mp4", data, mediaId = 1, pending = true, sourcePending = true)
        f.fake.finish(f.uri(1), "PXL_20261208_184459292.mp4", 641_575)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        val row = dao.byId(a)!!
        assertEquals(ItemState.DONE, row.state)
        assertEquals("PXL_20261208_184459292.mp4", row.displayName)
        assertEquals(641_575L, row.durationMs)
        assertFalse(row.sourcePending)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "PXL_20261208_184459292.mp4")))
        assertFalse(Files.exists(f.remote("ep1", "_PXL_abc.mp4")))
    }

    @Test fun rowDeletedBeforeItFinishedIsRemovedNotFailed() = runTest {
        f.configure()
        val bData = f.bytes(6000, 2)
        val a = f.enqueue("_PXL_abc.mp4", ByteArray(0), mediaId = 1, dateAdded = 100, present = false, sourcePending = true)
        val b = f.enqueue("b.mp4", bData, mediaId = 2, dateAdded = 200)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertNull(dao.byId(a))
        assertEquals(ItemState.DONE, dao.byId(b)!!.state)
    }

    @Test fun pendingCheckIoExceptionCountsOneAttemptAndLaterItemUploads() = runTest {
        f.configure()
        val a = f.enqueue("a.mp4", f.bytes(10_000), mediaId = 1, dateAdded = 100)
        val b = f.enqueue("b.mp4", f.bytes(6000, 2), mediaId = 2, dateAdded = 200)
        val reader = object : SourceReader by f.source {
            override fun isPending(uri: String): Boolean {
                if (uri == f.uri(1)) throw java.io.IOException("io")
                return f.source.isPending(uri)
            }
        }
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = reader).run(f.network) { false })
        assertEquals(1, dao.byId(a)!!.attempts)
        assertEquals(ItemState.QUEUED, dao.byId(a)!!.state)
        assertEquals(ItemState.DONE, dao.byId(b)!!.state)
    }

    @Test fun invalidProjectItemFailsOneAttemptAndLaterItemUploads() = runTest {
        f.configure()
        val a = f.enqueue("a.mp4", f.bytes(10_000), project = "a/b", mediaId = 1, dateAdded = 100)
        val b = f.enqueue("b.mp4", f.bytes(6000, 2), mediaId = 2, dateAdded = 200)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine().run(f.network) { false })
        val rowA = dao.byId(a)!!
        assertEquals(1, rowA.attempts)
        assertEquals("invalid project name", rowA.lastError)
        assertEquals(ItemState.DONE, dao.byId(b)!!.state)
    }

    @Test fun uploadRefreshesSizeBytesFromSource() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000), sizeBytes = 0)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(ItemState.DONE, dao.byId(id)!!.state)
        assertEquals(10_000L, dao.byId(id)!!.sizeBytes)
        val events = f.dao.events
        assertTrue(events.toString(), events.indexOf("size:10000") in 0 until events.indexOfFirst { it.startsWith("progress:") })
    }

    @Test fun failedTransferStillRefreshesSizeBytes() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000), sizeBytes = 0)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, 4096)).run(f.network) { false })
        val row = dao.byId(id)!!
        assertEquals(1, row.attempts)
        assertEquals(ItemState.QUEUED, row.state)
        assertEquals(10_000L, row.sizeBytes)
    }

    @Test fun sameSizeSkipRefreshesSizeBytes() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10_000), sizeBytes = 0)
        Files.createDirectories(f.remote("ep1", "a.mp4").parent)
        Files.write(f.remote("ep1", "a.mp4"), f.bytes(10_000, seed = 5))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertTrue(f.fake.opens.isEmpty())
        assertEquals(10_000L, dao.byId(id)!!.sizeBytes)
    }

    @Test fun growingSourceEndsWithLaterSize() = runTest {
        f.configure()
        val first = f.bytes(4_000)
        val id = f.enqueue("a.mp4", first, sizeBytes = 0)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(reader = FailingSourceReader(f.source, 2048)).run(f.network) { false })
        assertEquals(4_000L, dao.byId(id)!!.sizeBytes)
        val longer = first + f.bytes(3_000, seed = 9)
        f.fake.put(f.uri(1), longer, false)
        f.clock.advanceBy(10 * 60_000L)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(longer.size.toLong(), dao.byId(id)!!.sizeBytes)
        assertArrayEquals(longer, Files.readAllBytes(f.remote("ep1", "a.mp4")))
    }

    @Test fun failedAttemptRowRendersSourceSizeInLibrary() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(5_000_000), sizeBytes = 0)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(chunk = 65_536, reader = FailingSourceReader(f.source, 65_536)).run(f.network) { false })
        val row = dao.byId(id)!!
        val fm = dev.clipsync.ui.format.Formatters(f.clock, java.time.ZoneId.of("UTC"))
        assertTrue(fm.size(5_000_000) != fm.size(row.bytesUploaded))
        val snap = dev.clipsync.status.StatusSnapshot(
            false, dev.clipsync.status.BlockedReason.NONE, 0, 0, 0, null, "ep1", null,
            ConnectionResult.NotYet, dev.clipsync.status.SyncRunState.NONE, false,
        )
        val lib = dev.clipsync.ui.LibraryModel(fm, dev.clipsync.status.StatusCopy(fm))
            .build(listOf(row), null, null, dev.clipsync.status.StatusView(snap, null), dev.clipsync.data.Settings())
        assertTrue(lib.groups.flatMap { it.items }[0].meta.startsWith(fm.size(5_000_000)))
        assertEquals(5_000_000L, lib.header!!.totalBytes)
    }
}
