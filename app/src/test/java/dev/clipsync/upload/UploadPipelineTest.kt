package dev.clipsync.upload

import dev.clipsync.data.db.ItemState
import dev.clipsync.ssh.WriteProbe
import dev.clipsync.testing.RecordingUploadLogger
import dev.clipsync.testing.TestStores
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UploadPipelineTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    private val bound = UploadEngine.MAX_IN_FLIGHT_WRITES
    private val mb = 1 shl 20

    @Test fun writesArePipelinedUpToTheBound() = runTest {
        f.configure()
        val data = f.bytes(8 * mb)
        f.enqueue("a.mp4", data)
        val probe = WriteProbe(holdFirstUntil = bound - 1)
        f.server.writeProbe = probe
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = UploadEngine.MAX_CHUNK_BYTES).run(f.network) { false })
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertEquals(bound, probe.firstOutstanding)
        assertTrue("peak ${probe.peakOutstanding.get()}", probe.peakOutstanding.get() <= bound)
        assertEquals(8 * mb / UploadEngine.SFTP_WRITE_BYTES, probe.writes.get())
    }

    @Test fun boundHoldsWithoutHold() = runTest {
        f.configure()
        val data = f.bytes(8 * mb)
        f.enqueue("a.mp4", data)
        val probe = WriteProbe()
        f.server.writeProbe = probe
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = UploadEngine.MAX_CHUNK_BYTES).run(f.network) { false })
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertTrue("peak ${probe.peakOutstanding.get()}", probe.peakOutstanding.get() in 1..bound)
    }

    @Test fun progressEqualsPartSizeAtEveryReport() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(4 * mb))
        f.server.writeProbe = WriteProbe(holdFirstUntil = bound - 1)
        val part = f.remote("ep1", "a.mp4.part")
        val pairs = CopyOnWriteArrayList<Pair<Long, Long>>()
        f.dao.onProgress = { b -> if (b > 0) pairs.add(b to Files.size(part)) }
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = mb).run(f.network) { false })
        assertTrue(pairs.isNotEmpty())
        pairs.forEach { assertEquals(it.first, it.second) }
    }

    @Test fun partSizeEqualsProgressAtEveryReread() = runTest {
        f.configure()
        f.enqueue("a.mp4", f.bytes(4 * mb))
        f.server.writeProbe = WriteProbe(holdFirstUntil = bound - 1)
        val part = f.remote("ep1", "a.mp4.part")
        val seen = CopyOnWriteArrayList<Pair<Long, Long>>()
        f.dao.onById = { _ ->
            val last = f.dao.progress.lastOrNull()
            if (last != null && Files.exists(part)) seen.add(last to Files.size(part))
        }
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = mb).run(f.network) { false })
        assertTrue(seen.isNotEmpty())
        seen.forEach { assertEquals(it.first, it.second) }
    }

    @Test fun rowRereadEvery4MbAndBeforeRename() = runTest {
        f.configure()
        val total = 20L * mb
        f.enqueue("a.mp4", f.bytes(total.toInt()))
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = UploadEngine.MAX_CHUNK_BYTES).run(f.network) { false })
        val ev = f.dao.events.filter { it.startsWith("progress:") || it == "byId" || it.startsWith("done:") }
        ev.forEachIndexed { i, e ->
            val p = if (e.startsWith("progress:")) e.removePrefix("progress:").toLong() else -1L
            if (p in 1 until total) {
                assertEquals("byId", ev[i + 1])
            }
        }
        assertTrue(ev.count { it == "byId" } >= 5)
        val last = ev.indexOf("progress:$total")
        val done = ev.indexOfFirst { it.startsWith("done:") }
        assertEquals(1, ev.subList(last, done).count { it == "byId" })
    }

    @Test fun stopBetweenChunksLeavesAcknowledgedPartAndResumes() = runTest {
        f.configure()
        val total = 4 * mb
        val data = f.bytes(total)
        val id = f.enqueue("a.mp4", data)
        f.server.writeProbe = WriteProbe(holdFirstUntil = bound - 1)
        assertEquals(RunResult.INTERRUPTED, f.engine(chunk = mb).run(f.network) { f.dao.progress.any { it >= mb } })
        assertEquals(ItemState.UPLOADING, stores.taggedItemDao.byId(id)!!.state)
        val partSize = Files.size(f.remote("ep1", "a.mp4.part"))
        assertEquals(f.dao.progress.last(), partSize)
        assertEquals(0L, partSize % mb)
        assertTrue(partSize in 1 until total.toLong())
        f.server.writeProbe = null
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = mb).run(f.network) { false })
        assertEquals(f.uri(1) to partSize, f.fake.opens.last())
        val starts = f.logger.events.filterIsInstance<RecordingUploadLogger.Event.Start>()
        assertEquals(partSize, starts.last().offset)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun writeErrorFailsAttempt() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(4 * mb))
        f.server.writeProbe = WriteProbe(failAt = 5)
        assertEquals(RunResult.FAILED_ATTEMPT, f.engine(chunk = mb).run(f.network) { false })
        val row = stores.taggedItemDao.byId(id)!!
        assertEquals(ItemState.QUEUED, row.state)
        assertEquals(1, row.attempts)
        assertTrue(row.lastError!!.startsWith("transfer failed: "))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        assertTrue(f.logger.events.none { it is RecordingUploadLogger.Event.Done })
    }

    @Test fun resumeFromPartIsPipelined() = runTest {
        f.configure()
        val data = f.bytes(4 * mb)
        f.enqueue("a.mp4", data)
        val part = f.remote("ep1", "a.mp4.part")
        Files.createDirectories(part.parent)
        Files.write(part, data.copyOf(mb))
        val probe = WriteProbe(holdFirstUntil = bound - 1)
        f.server.writeProbe = probe
        assertEquals(RunResult.DONE_ALL, f.engine(chunk = mb).run(f.network) { false })
        assertEquals(listOf(f.uri(1) to mb.toLong()), f.fake.opens)
        assertEquals(mb.toLong(), f.logger.events.filterIsInstance<RecordingUploadLogger.Event.Start>().first().offset)
        assertEquals(bound, probe.firstOutstanding)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
    }
}
