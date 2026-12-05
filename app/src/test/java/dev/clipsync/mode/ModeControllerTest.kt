package dev.clipsync.mode

import dev.clipsync.core.FakeClock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.Session
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.Reconciler
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.TestStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val MIN = 60_000L
private const val S = 10_000_000L

@RunWith(RobolectricTestRunner::class)
class ModeControllerTest {
    @get:Rule val stores = TestStores()
    private val media = FakeMediaSource()
    private val clock = FakeClock(S)

    private fun controller(): ModeController {
        val r = Reconciler(
            stores.sessionDao, stores.taggedItemDao, stores.exclusionDao,
            stores.settingsRepository, media, clock,
        )
        return ModeController(stores.sessionDao, stores.settingsRepository, r, clock)
    }

    private fun clip(id: Long, at: Long) = MediaItem(id, "content://m/$id", "c$id.mp4", 10, at, "video/mp4", 1L, false)
    private fun name(s: String) = ProjectName.parse(s)!!
    private suspend fun sessions() = stores.sessionDao.all()
    private suspend fun row(id: Long) = stores.taggedItemDao.byMediaStoreId(id)
    private suspend fun project(p: String) = stores.settingsRepository.setCurrentProject(name(p))

    @Test fun startOpensSessionForCurrentProject() = runTest {
        project("ep3")
        val c = controller()
        assertEquals(ModeResult.STARTED, c.start())
        val s = sessions().single()
        assertEquals("ep3", s.project); assertEquals(S, s.startedAt); assertNull(s.endedAt)
        assertTrue(c.isOn())
    }

    @Test fun startWithoutProjectReturnsNoProject() = runTest {
        assertEquals(ModeResult.NO_PROJECT, controller().start())
        assertTrue(sessions().isEmpty())
    }

    @Test fun secondStartReturnsAlreadyOn() = runTest {
        project("ep3")
        val c = controller()
        c.start()
        assertEquals(ModeResult.ALREADY_ON, c.start())
        assertEquals(1, sessions().size)
    }

    @Test fun stopClosesAtNowAndReconciles() = runTest {
        project("ep3")
        val c = controller()
        c.start()
        media.add(clip(1, S + MIN))
        clock.advanceBy(5 * MIN)
        c.stop()
        assertFalse(c.isOn())
        assertEquals(S + 5 * MIN, sessions().single().endedAt)
        assertNotNull(row(1))
    }

    @Test fun secondStopIsNoOp() = runTest {
        project("ep3")
        val c = controller()
        c.start(); clock.advanceBy(MIN); c.stop()
        val before = sessions(); val queries = media.queries.size
        clock.advanceBy(MIN)
        c.stop()
        assertEquals(before, sessions())
        assertEquals(queries, media.queries.size)
    }

    private suspend fun processDeathSession() {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        project("ep3")
        stores.sessionDao.insert(Session(project = "ep3", startedAt = S, endedAt = null))
        media.add(clip(1, S + 10 * MIN), clip(2, S + 55 * MIN))
        clock.nowMillis = S + 300 * MIN
    }

    @Test fun stopAfterProcessDeathClosesAtDeadlineNotNow() = runTest {
        processDeathSession()
        controller().stop()
        assertEquals(S + 40 * MIN, sessions().single().endedAt)
    }

    @Test fun stopAfterProcessDeathTagsInWindowClipOnly() = runTest {
        processDeathSession()
        controller().stop()
        assertNotNull(row(1)); assertNull(row(2))
    }

    @Test fun startWithPassedDeadlineClosesOldThenOpensNew() = runTest {
        processDeathSession()
        assertEquals(ModeResult.STARTED, controller().start())
        val all = sessions()
        assertEquals(S + 40 * MIN, all[0].endedAt)
        assertEquals(S + 300 * MIN, all[1].startedAt); assertNull(all[1].endedAt)
    }

    @Test fun changeProjectWithPassedDeadlineClosesOldAndOpensNothing() = runTest {
        processDeathSession()
        controller().changeProject(name("other"))
        assertEquals(S + 40 * MIN, sessions().single().endedAt)
        assertEquals("other", stores.settingsRepository.current().currentProject?.value)
    }

    @Test fun changeProjectWhileOnSplitsSessions() = runTest {
        project("a")
        val c = controller()
        c.start()
        media.add(clip(1, S + MIN), clip(2, S + 6 * MIN))
        clock.advanceBy(5 * MIN)
        c.changeProject(name("b"))
        val all = sessions()
        assertEquals(2, all.size)
        assertEquals("a", all[0].project); assertEquals(S + 5 * MIN, all[0].endedAt)
        assertEquals("b", all[1].project); assertEquals(S + 5 * MIN, all[1].startedAt); assertNull(all[1].endedAt)
        assertEquals("b", stores.settingsRepository.current().currentProject?.value)
        clock.advanceBy(5 * MIN)
        c.stop()
        assertEquals("a", row(1)!!.project); assertEquals("b", row(2)!!.project)
    }

    @Test fun changeProjectWhileOffOnlySetsProject() = runTest {
        controller().changeProject(name("b"))
        assertTrue(sessions().isEmpty())
        assertEquals("b", stores.settingsRepository.current().currentProject?.value)
    }

    @Test fun changeToSameProjectWhileOnDoesNotSplit() = runTest {
        project("a")
        val c = controller()
        c.start(); clock.advanceBy(MIN)
        c.changeProject(name("a"))
        assertEquals(1, sessions().size)
    }

    @Test fun enforceAfterDeadlineClosesAtDeadline() = runTest {
        processDeathSession()
        assertTrue(controller().enforceAutoOff(clock.now()))
        assertEquals(S + 40 * MIN, sessions().single().endedAt)
        assertNull(row(2))
    }

    @Test fun enforceExactlyAtDeadlineCloses() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        assertTrue(controller().enforceAutoOff(S + 30 * MIN))
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
    }

    @Test fun enforceBeforeDeadlineDoesNothing() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        media.add(clip(1, S + MIN))
        assertFalse(controller().enforceAutoOff(S + 29 * MIN))
        assertNull(sessions().single().endedAt)
        assertNull(row(1))
    }

    @Test fun enforceWithNeverReturnsFalse() = runTest {
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.NEVER)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        assertFalse(controller().enforceAutoOff(S + 10_000 * MIN))
        assertNull(sessions().single().endedAt)
    }

    @Test fun enforceWithoutSessionReturnsFalse() = runTest {
        assertFalse(controller().enforceAutoOff(S + 10_000 * MIN))
    }

    @Test fun startMidSecondTagsClipInSameSecond() = runTest {
        project("a")
        clock.nowMillis = S + 500
        val c = controller()
        c.start()
        media.add(clip(1, S))
        clock.advanceBy(5 * MIN)
        c.stop()
        assertEquals("a", row(1)?.project)
    }

    @Test fun changeProjectMidSecondSendsSwitchSecondClipToNewProject() = runTest {
        project("a")
        clock.nowMillis = S + 500
        val c = controller()
        c.start()
        clock.nowMillis = S + 5 * MIN + 300
        c.changeProject(name("b"))
        media.add(clip(1, S + 5 * MIN), clip(2, S + 5 * MIN - 1000))
        clock.advanceBy(5 * MIN)
        c.stop()
        assertEquals("b", row(1)?.project)
        assertEquals("a", row(2)?.project)
        assertEquals(S + 5 * MIN + 300, sessions()[0].endedAt)
        assertEquals(S + 5 * MIN + 300, sessions()[1].startedAt)
    }

    @Test fun stopMidSecondExcludesClipInStopSecond() = runTest {
        project("a")
        val c = controller()
        c.start()
        clock.nowMillis = S + 5 * MIN + 400
        media.add(clip(1, S + 5 * MIN))
        c.stop()
        assertNull(row(1))
        assertEquals(S + 5 * MIN + 400, sessions().single().endedAt)
    }

    @Test fun concurrentStartsOpenOneSession() = runTest {
        project("ep3")
        val c = controller()
        val results = withContext(Dispatchers.Default) {
            listOf(async { c.start() }, async { controller().start() }).awaitAll()
        }
        assertEquals(1, sessions().size)
        assertEquals(setOf(ModeResult.STARTED, ModeResult.ALREADY_ON), results.toSet())
    }
}
