package dev.clipsync.commands

import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.core.FakeClock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.mode.ModeResult
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.UntagResult
import dev.clipsync.testing.FakeMediaSource
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.FakeUploadScheduler.Call
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.upload.EngineFixture
import dev.clipsync.work.ModeEnforcerRegistry
import dev.clipsync.work.ModeGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val MIN = 60_000L
private const val S = 10_000_000L

@RunWith(RobolectricTestRunner::class)
class CommandsTest {
    @get:Rule val stores = TestStores()
    private val media = FakeMediaSource()
    private val clock = FakeClock(S)
    private val modeScheduler = FakeModeScheduler()
    private val upload = FakeUploadScheduler()
    private val graph by lazy { TestAppGraph(stores, clock = clock, mediaSource = media, uploadScheduler = upload) }

    @After fun tearDown() {
        AppGraphs.reset(); ModeGraph.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset()
    }

    private fun commands(uploads: UploadScheduler = upload) = Commands(
        graph.modeController, modeScheduler, uploads, graph.untag, stores.settingsRepository, graph.status,
        { stores.sessionDao.active()?.let { graph.reconciler.autoOffDeadline(it) } },
        stores.sessionDao, stores.taggedItemDao, clock,
    )

    private fun name(s: String) = ProjectName.parse(s)!!
    private suspend fun project(p: String) = stores.settingsRepository.setCurrentProject(name(p))
    private suspend fun delay(d: AutoOffDelay) = stores.settingsRepository.setAutoOffDelay(d)
    private suspend fun sessions() = stores.sessionDao.all()
    private fun clip(id: Long, at: Long) = MediaItem(id, "content://m/$id", "c$id.mp4", 10, at, "video/mp4", 1L, false)

    private suspend fun queueItem(msId: Long, sessionId: Long?) {
        stores.taggedItemDao.insertIgnore(
            TaggedItem(
                mediaStoreId = msId, contentUri = "content://m/$msId", displayName = "n$msId.mp4", sizeBytes = 100,
                dateAddedMillis = msId, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = sessionId,
                state = ItemState.QUEUED, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
            ),
        )
    }

    /** An open session started at [S] with a 30 minute delay and one queued item in it, clock past the deadline. */
    private suspend fun passedDeadlineWithPending() {
        delay(AutoOffDelay.MIN_30)
        project("p")
        val id = stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        queueItem(1, id)
        clock.nowMillis = S + 300 * MIN
    }

    // ModeController.stop return value

    @Test fun stopReturnsTrueWhenItClosedASession() = runTest {
        project("p")
        graph.modeController.start()
        clock.advanceBy(MIN)
        assertTrue(graph.modeController.stop())
    }

    @Test fun stopReturnsFalseWithNoSession() = runTest {
        assertFalse(graph.modeController.stop())
    }

    @Test fun secondStopReturnsFalse() = runTest {
        project("p")
        graph.modeController.start()
        graph.modeController.stop()
        assertFalse(graph.modeController.stop())
    }

    @Test fun stopReturnsTrueWhenItsEnforcementClosedPassedDeadline() = runTest {
        passedDeadlineWithPending()
        assertTrue(graph.modeController.stop())
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
    }

    // startMode

    @Test fun startModeOpensSessionResetsGiveUpAndStartsJobs() = runTest {
        project("p"); delay(AutoOffDelay.MIN_30)
        stores.settingsRepository.setTagPhotos(true)
        graph.status.markGaveUp()
        assertEquals(ModeResult.STARTED, commands().startMode())
        assertEquals(1, sessions().size)
        assertFalse(graph.status.status.first().gaveUp)
        assertEquals(listOf<ModeCall>(ModeCall.Started(true, S + 30 * MIN)), modeScheduler.calls)
        assertTrue(upload.calls.isEmpty())
    }

    @Test fun startModeWithoutProjectCallsNothing() = runTest {
        assertEquals(ModeResult.NO_PROJECT, commands().startMode())
        assertTrue(sessions().isEmpty())
        assertTrue(modeScheduler.calls.isEmpty())
        assertTrue(upload.calls.isEmpty())
    }

    @Test fun startModeWhileOnSchedulesNothing() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        val before = modeScheduler.calls.size
        assertEquals(ModeResult.ALREADY_ON, c.startMode())
        assertTrue(modeScheduler.calls.drop(before).none { it is ModeCall.Started })
    }

    @Test fun startModeWithPassedDeadlineClosesOldSessionFirst() = runTest {
        passedDeadlineWithPending()
        assertEquals(ModeResult.STARTED, commands().startMode())
        val all = sessions()
        assertEquals(S + 30 * MIN, all[0].endedAt)
        assertNull(all[1].endedAt)
        assertEquals(ModeCall.Stopped, modeScheduler.calls.first())
        assertTrue(modeScheduler.calls.last() is ModeCall.Started)
        assertEquals(1, upload.count(Call.REQUEST_UPLOAD))
    }

    // stopMode

    @Test fun stopModeWithPendingStopsJobsAndRequestsUpload() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        queueItem(1, sessions().single().id)
        clock.advanceBy(MIN)
        c.stopMode()
        assertEquals(S + MIN, sessions().single().endedAt)
        assertEquals(ModeCall.Stopped, modeScheduler.calls.last())
        assertEquals(1, upload.count(Call.REQUEST_UPLOAD))
    }

    @Test fun stopModeWithoutPendingRequestsNoUpload() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        c.stopMode()
        assertEquals(ModeCall.Stopped, modeScheduler.calls.last())
        assertEquals(0, upload.count(Call.REQUEST_UPLOAD))
    }

    @Test fun secondStopModeDoesNothing() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        queueItem(1, sessions().single().id)
        c.stopMode()
        val modeCalls = modeScheduler.calls; val uploadCalls = upload.calls
        c.stopMode()
        assertEquals(modeCalls, modeScheduler.calls)
        assertEquals(uploadCalls, upload.calls)
    }

    @Test fun stopModeRacingEnforceStopsOnce() = runTest {
        passedDeadlineWithPending()
        val c = commands()
        withContext(Dispatchers.Default) { listOf(async { c.stopMode() }, async { c.enforce() }).awaitAll() }
        assertEquals(1, modeScheduler.calls.count { it == ModeCall.Stopped })
        assertEquals(1, upload.count(Call.REQUEST_UPLOAD))
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
    }

    // simple delegations

    @Test fun syncNowCallsSchedulerOnce() = runTest {
        commands().syncNow()
        assertEquals(listOf(Call.SYNC_NOW), upload.calls)
    }

    @Test fun stopSyncCallsSchedulerOnce() = runTest {
        commands().stopSync()
        assertEquals(listOf(Call.STOP_SYNC), upload.calls)
    }

    @Test fun uploadNowSetsFlagBeforeNetworkChange() = runTest {
        var flagAtCall: Boolean? = null
        val recording = object : UploadScheduler {
            val inner = FakeUploadScheduler()
            override fun requestUpload() = inner.requestUpload()
            override fun syncNow() = inner.syncNow()
            override fun stopSync() = inner.stopSync()
            override fun requiredNetworkChanged() {
                flagAtCall = kotlinx.coroutines.runBlocking { stores.settingsRepository.current().uploadNowActive }
                inner.requiredNetworkChanged()
            }
        }
        commands(recording).uploadNow()
        assertEquals(true, flagAtCall)
        assertEquals(listOf(Call.REQUIRED_NETWORK_CHANGED), recording.inner.calls)
    }

    @Test fun setAllowMobileDataWritesBeforeNetworkChange() = runTest {
        var valueAtCall: Boolean? = null
        val recording = object : UploadScheduler {
            val inner = FakeUploadScheduler()
            override fun requestUpload() = inner.requestUpload()
            override fun syncNow() = inner.syncNow()
            override fun stopSync() = inner.stopSync()
            override fun requiredNetworkChanged() {
                valueAtCall = kotlinx.coroutines.runBlocking { stores.settingsRepository.current().allowMobileData }
                inner.requiredNetworkChanged()
            }
        }
        commands(recording).setAllowMobileData(true)
        assertEquals(true, valueAtCall)
        assertEquals(listOf(Call.REQUIRED_NETWORK_CHANGED), recording.inner.calls)
    }

    @Test fun setAllowMobileDataFalseWrites() = runTest {
        stores.settingsRepository.setAllowMobileData(true)
        commands().setAllowMobileData(false)
        assertEquals(false, stores.settingsRepository.current().allowMobileData)
        assertEquals(listOf(Call.REQUIRED_NETWORK_CHANGED), upload.calls)
    }

    @Test fun untagLastRemovesNewestPendingItem() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        queueItem(1, sessions().single().id)
        assertEquals(UntagResult.REMOVED, c.untagLast())
        assertNull(stores.taggedItemDao.byMediaStoreId(1))
    }

    @Test fun untagLastWithNoSessionIsNothing() = runTest {
        assertEquals(UntagResult.NOTHING, commands().untagLast())
    }

    // untag(itemId) and retry(itemId)

    @Test fun untagQueuedItemRemovesRowAndExcludes() = runTest {
        queueItem(1, null)
        val id = stores.taggedItemDao.byMediaStoreId(1)!!.id
        assertEquals(UntagResult.REMOVED, commands().untag(id))
        assertNull(stores.taggedItemDao.byId(id))
        assertTrue(stores.exclusionDao.contains(1))
    }

    @Test fun untagUnknownIdIsNothing() = runTest {
        assertEquals(UntagResult.NOTHING, commands().untag(999))
        assertEquals(emptyList<Long>(), stores.exclusionDao.all())
    }

    @Test fun retryResetsFailedItemThenSyncsOnce() = runTest {
        queueItem(1, null)
        val id = stores.taggedItemDao.byMediaStoreId(1)!!.id
        stores.taggedItemDao.markFailedAttempt(id, 5, "x")
        assertEquals(ItemState.FAILED, stores.taggedItemDao.byId(id)!!.state)
        var atSync: TaggedItem? = null
        val recording = object : UploadScheduler {
            val inner = FakeUploadScheduler()
            override fun requestUpload() = inner.requestUpload()
            override fun syncNow() {
                atSync = kotlinx.coroutines.runBlocking { stores.taggedItemDao.byId(id) }
                inner.syncNow()
            }
            override fun stopSync() = inner.stopSync()
            override fun requiredNetworkChanged() = inner.requiredNetworkChanged()
        }
        commands(recording).retry(id)
        assertEquals(listOf(ItemState.QUEUED, 0, null), atSync?.let { listOf(it.state, it.attempts, it.lastError) })
        val row = stores.taggedItemDao.byId(id)!!
        assertEquals(ItemState.QUEUED, row.state)
        assertEquals(0, row.attempts)
        assertNull(row.lastError)
        assertEquals(listOf(Call.SYNC_NOW), recording.inner.calls)
    }

    @Test fun retryOfDeletedSourceFailsAgainOnNextRun() = runTest {
        EngineFixture(stores).use { f ->
            f.configure()
            val a = f.enqueue("a.mp4", f.bytes(10_000), state = ItemState.FAILED, attempts = 5, present = false)
            commands().retry(a)
            f.engine().run(f.network) { false }
            val row = stores.taggedItemDao.byId(a)!!
            assertEquals(ItemState.FAILED, row.state)
            assertEquals(5, row.attempts)
            assertEquals("source deleted from phone", row.lastError)
        }
    }

    // changeProject

    @Test fun changeProjectWhileOnSplitsAndRearmsDeadline() = runTest {
        project("a"); delay(AutoOffDelay.MIN_30)
        val c = commands()
        c.startMode()
        clock.advanceBy(5 * MIN)
        c.changeProject(name("b"))
        assertEquals(2, sessions().size)
        assertEquals("b", stores.settingsRepository.current().currentProject?.value)
        assertEquals(ModeCall.DeadlineChanged(S + 35 * MIN), modeScheduler.calls.last())
    }

    @Test fun changeProjectWhileOffPersistsOnly() = runTest {
        commands().changeProject(name("b"))
        assertEquals("b", stores.settingsRepository.current().currentProject?.value)
        assertTrue(sessions().isEmpty())
        assertTrue(modeScheduler.calls.isEmpty())
    }

    @Test fun changeProjectWithPassedDeadlineStopsOldSessionOnly() = runTest {
        passedDeadlineWithPending()
        commands().changeProject(name("other"))
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
        assertEquals("other", stores.settingsRepository.current().currentProject?.value)
        assertEquals(listOf<ModeCall>(ModeCall.Stopped), modeScheduler.calls)
        assertEquals(1, upload.count(Call.REQUEST_UPLOAD))
    }

    // settings

    @Test fun setTagPhotosWhileOnPersistsAndUpdatesTriggers() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        c.setTagPhotos(false)
        assertFalse(stores.settingsRepository.current().tagPhotos)
        assertEquals(ModeCall.TriggerUrisChanged(false), modeScheduler.calls.last())
    }

    @Test fun setTagPhotosWhileOffPersistsOnly() = runTest {
        commands().setTagPhotos(false)
        assertFalse(stores.settingsRepository.current().tagPhotos)
        assertTrue(modeScheduler.calls.isEmpty())
    }

    @Test fun setAutoOffDelayWhileOnPersistsAndMovesDeadline() = runTest {
        project("p"); delay(AutoOffDelay.MIN_30)
        val c = commands()
        c.startMode()
        c.setAutoOffDelay(AutoOffDelay.HOUR_1)
        assertEquals(AutoOffDelay.HOUR_1, stores.settingsRepository.current().autoOffDelay)
        assertEquals(ModeCall.DeadlineChanged(S + 60 * MIN), modeScheduler.calls.last())
    }

    @Test fun setAutoOffDelayNeverClearsDeadline() = runTest {
        project("p")
        val c = commands()
        c.startMode()
        c.setAutoOffDelay(AutoOffDelay.NEVER)
        assertEquals(ModeCall.DeadlineChanged(null), modeScheduler.calls.last())
    }

    @Test fun setAutoOffDelayWhileOffPersistsOnly() = runTest {
        commands().setAutoOffDelay(AutoOffDelay.HOUR_4)
        assertEquals(AutoOffDelay.HOUR_4, stores.settingsRepository.current().autoOffDelay)
        assertTrue(modeScheduler.calls.isEmpty())
    }

    // enforce

    @Test fun enforcePassedDeadlineClosesAtDeadlineAndRequestsUpload() = runTest {
        passedDeadlineWithPending()
        commands().enforce()
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
        assertEquals(listOf<ModeCall>(ModeCall.Stopped), modeScheduler.calls)
        assertEquals(1, upload.count(Call.REQUEST_UPLOAD))
    }

    @Test fun enforcePassedDeadlineWithoutPendingRequestsNoUpload() = runTest {
        delay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        clock.nowMillis = S + 300 * MIN
        commands().enforce()
        assertEquals(listOf<ModeCall>(ModeCall.Stopped), modeScheduler.calls)
        assertEquals(0, upload.count(Call.REQUEST_UPLOAD))
    }

    @Test fun enforceMovedDeadlineRearmsWithoutStopping() = runTest {
        delay(AutoOffDelay.MIN_30)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        media.add(clip(1, S + 20 * MIN))
        clock.nowMillis = S + 35 * MIN
        commands().enforce()
        assertEquals(listOf<ModeCall>(ModeCall.DeadlineChanged(S + 50 * MIN)), modeScheduler.calls)
        assertTrue(upload.calls.isEmpty())
        assertNull(sessions().single().endedAt)
    }

    @Test fun enforceWithModeOffCallsNothing() = runTest {
        commands().enforce()
        assertTrue(modeScheduler.calls.isEmpty())
        assertTrue(upload.calls.isEmpty())
    }

    // onAppStart

    @Test fun onAppStartWithPassedDeadlineClosesAndNeverTouchesUpload() = runTest {
        passedDeadlineWithPending()
        stores.settingsRepository.setTagPhotos(true)
        commands().onAppStart()
        assertEquals(S + 30 * MIN, sessions().single().endedAt)
        assertEquals(
            listOf(ModeCall.Stopped, ModeCall.EnsureModeJobs(false, true, null)),
            modeScheduler.calls,
        )
        assertTrue(upload.calls.isEmpty())
    }

    @Test fun onAppStartWithModeOnEnsuresJobsWithDeadline() = runTest {
        project("p"); delay(AutoOffDelay.MIN_30)
        stores.settingsRepository.setTagPhotos(true)
        stores.sessionDao.insert(Session(project = "p", startedAt = S, endedAt = null))
        clock.nowMillis = S + 5 * MIN
        commands().onAppStart()
        assertEquals(ModeCall.EnsureModeJobs(true, true, S + 30 * MIN), modeScheduler.calls.last())
        assertTrue(upload.calls.isEmpty())
    }

    // CommandsGraph

    @Test fun commandsGraphRegistersEnforcerAndCaches() {
        AppGraphs.install(graph)
        ModeGraph.install(modeScheduler)
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val a = CommandsGraph.commands(ctx)
        assertSame(a, ModeEnforcerRegistry.get())
        assertSame(a, CommandsGraph.commands(ctx))
    }

    @Test fun installedCommandsAreReturnedAndRegistered() {
        val c = commands()
        CommandsGraph.install(c)
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertSame(c, CommandsGraph.commands(ctx))
        assertSame(c, ModeEnforcerRegistry.get())
    }
}
