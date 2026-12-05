package dev.clipsync.upload

import dev.clipsync.data.db.ItemState
import dev.clipsync.testing.TestStores
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UploadWaitTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    @Test fun pendingItemIsSkippedThenUploadedOnceItClears() = runTest {
        f.configure()
        val a = f.enqueue("a.mp4", f.bytes(5000, 1), mediaId = 1, dateAdded = 100, pending = true)
        val b = f.enqueue("b.mp4", f.bytes(5000, 2), mediaId = 2, dateAdded = 200)
        f.onDelay = { n -> if (n == 3) f.fake.setPending(f.uri(1), false) }
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(ItemState.DONE, stores.taggedItemDao.byId(a)!!.state)
        assertEquals(ItemState.DONE, stores.taggedItemDao.byId(b)!!.state)
        assertEquals(listOf("done:$b", "done:$a"), f.dao.events.filter { it.startsWith("done:") })
        assertTrue(f.delays.size < 24)
    }

    @Test fun neverClearingPendingItemWaitsTwoMinutesThenDoneAll() = runTest {
        f.configure()
        stores.settingsRepository.setUploadNowActive(true)
        val id = f.enqueue("a.mp4", f.bytes(5000), pending = true)
        assertEquals(RunResult.DONE_ALL, f.engine().run(f.network) { false })
        assertEquals(List(24) { 5000L }, f.delays.toList())
        assertEquals(25, f.source.checks(f.uri(1)))
        assertEquals(ItemState.QUEUED, stores.taggedItemDao.byId(id)!!.state)
        assertTrue(stores.settingsRepository.current().uploadNowActive)
        assertFalse(Files.exists(f.remote("ep1", "a.mp4.part")))
    }

    @Test fun stopDuringWaitInterruptsPromptly() = runTest {
        f.configure()
        val id = f.enqueue("a.mp4", f.bytes(5000), pending = true)
        f.onDelay = { n -> if (n == 4) f.stopped = true }
        assertEquals(RunResult.INTERRUPTED, f.engine().run(f.network) { f.stopped })
        assertEquals(4, f.delays.size)
        assertEquals(ItemState.QUEUED, stores.taggedItemDao.byId(id)!!.state)
    }
}
