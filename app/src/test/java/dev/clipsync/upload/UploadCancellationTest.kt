package dev.clipsync.upload

import dev.clipsync.data.db.ItemState
import dev.clipsync.testing.TestStores
import java.nio.file.Files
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
class UploadCancellationTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    @Test fun rowDeletedMidUploadStopsAndRemovesPart() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(10 * 4096))
        f.dao.onById = { n -> if (n == 2) stores.taggedItemDao.delete(id) }
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        assertTrue("read ${f.fake.bytesRead}", f.fake.bytesRead <= 3 * 4096)
    }

    @Test fun rowDeletedBeforeRenameLeavesNoFiles() = runTest {
        f.configure()
        val size = 3 * 4096L
        val id = f.enqueue("a.mp4", f.bytes(size.toInt()))
        f.dao.onById = { if (f.dao.progress.lastOrNull() == size) stores.taggedItemDao.delete(id) }
        f.engine().run(f.network) { false }
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun rowAndPartRemovedAfterLastChunkIsGone() = runTest {
        f.configure()
        val size = 3 * 4096L
        val id = f.enqueue("a.mp4", f.bytes(size.toInt()))
        f.dao.onProgress = { b ->
            if (b == size) {
                stores.taggedItemDao.delete(id)
                Files.deleteIfExists(f.remote("ep1", "a.mp4.part"))
            }
        }
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        assertTrue(f.logger.events.none { it is dev.clipsync.testing.RecordingUploadLogger.Event.Done })
    }

    @Test fun stopMidFileInterruptsKeepingPartAndUploadingState() = runTest {
        f.configure()
        val total = 10 * 4096
        val id = f.enqueue("a.mp4", f.bytes(total))
        val result = f.engine().run(f.network) { f.dao.progress.any { it >= 8192 } }
        assertEquals(RunResult.INTERRUPTED, result)
        assertEquals(ItemState.UPLOADING, stores.taggedItemDao.byId(id)!!.state)
        val size = Files.size(f.remote("ep1", "a.mp4.part"))
        assertTrue(size in 1 until total)
        assertEquals(0L, size % 4096)
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
    }

    @Test fun nextRunResumesInterruptedItemFromPartOffset() = runTest {
        f.configure()
        val data = f.bytes(10 * 4096)
        val id = f.enqueue("a.mp4", data)
        f.engine().run(f.network) { f.dao.progress.any { it >= 8192 } }
        val partSize = Files.size(f.remote("ep1", "a.mp4.part"))
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(ItemState.DONE, stores.taggedItemDao.byId(id)!!.state)
        assertArrayEquals(data, Files.readAllBytes(f.remote("ep1", "a.mp4")))
        assertEquals(f.uri(1) to partSize, f.fake.opens.last())
    }
}
