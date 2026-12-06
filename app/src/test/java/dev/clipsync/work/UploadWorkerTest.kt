package dev.clipsync.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.clipsync.app.AppGraphs
import dev.clipsync.core.FakeClock
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeNetworkState
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.upload.EngineFixture
import dev.clipsync.upload.RunResult
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UploadWorkerTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var wm: WorkManager
    private var fixture: EngineFixture? = null
    private val min = 60_000L

    @Before fun setUp() {
        FollowUpGate.closeAndConsume(FollowUpGate.open())
        val config = Configuration.Builder().setExecutor(Executors.newCachedThreadPool()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        wm = WorkManager.getInstance(context)
    }

    @After fun tearDown() {
        AppGraphs.reset()
        FollowUpGate.closeAndConsume(FollowUpGate.open())
        fixture?.close()
    }

    private fun install(graph: TestAppGraph) = graph.also { AppGraphs.install(it) }

    private fun doWork(): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<UploadWorker>(context).build().doWork() }

    private fun infos() = wm.getWorkInfosForUniqueWork(WorkNames.UPLOAD).get()
    private fun unfinished() = infos().filter { !it.state.isFinished }
    private fun spec(id: UUID) = WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(id.toString())!!
    private fun delaySeconds(id: UUID) = spec(id).initialDelay / 1000

    private suspend fun modeOn() { stores.sessionDao.insert(Session(project = "p", startedAt = 0, endedAt = null)) }

    private suspend fun queued(attempts: Int) {
        stores.taggedItemDao.insertIgnore(
            dev.clipsync.data.db.TaggedItem(
                mediaStoreId = 1, contentUri = "content://x/1", displayName = "a.mp4", sizeBytes = 10, dateAddedMillis = 1,
                mimeType = "video/mp4", durationMs = null, project = "p", sessionId = null, state = ItemState.QUEUED,
                bytesUploaded = 0, attempts = attempts, lastError = null, uploadedAt = null, routeUsed = null,
            ),
        )
    }

    @Test fun reconcileRunsBeforeEngine() {
        val g = install(TestAppGraph(stores))
        doWork()
        assertEquals(listOf("reconcile", "engine"), g.calls)
    }

    @Test fun doneAllEnqueuesNothingAndSucceeds() {
        install(TestAppGraph(stores))
        assertEquals(ListenableWorker.Result.success(), doWork())
        assertTrue(unfinished().isEmpty())
    }

    @Test fun noRouteModeOnEnqueuesDelayedFollowUpAndIncrementsStreak() = runBlocking {
        val g = install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.NO_ROUTE)))
        modeOn()
        g.status.setRetryStreak(2)
        assertEquals(ListenableWorker.Result.success(), doWork())
        val a = unfinished()
        assertEquals(1, a.size)
        assertEquals(120L, delaySeconds(a[0].id))
        assertEquals(3, g.status.retryStreak())
    }

    @Test fun noRouteModeOffWithinWindowFollowsUpWithoutGivingUp() = runBlocking {
        val clock = FakeClock(10 * min - 1000)
        val g = install(TestAppGraph(stores, clock = clock, engineRun = TestAppGraph.scripted(RunResult.NO_ROUTE)))
        g.status.markNoRouteSince(0)
        doWork()
        assertEquals(1, unfinished().size)
        assertEquals(1, g.status.retryStreak())
    }

    @Test fun giveUpLeavesNoWorkAndMarksGaveUp() = runBlocking {
        val clock = FakeClock(10 * min)
        val g = install(TestAppGraph(stores, clock = clock, engineRun = TestAppGraph.scripted(RunResult.NO_ROUTE)))
        g.status.markNoRouteSince(0)
        doWork()
        assertTrue(unfinished().isEmpty())
        assertTrue(giveUpMarked(g))
    }

    private suspend fun giveUpMarked(g: TestAppGraph): Boolean =
        stores.statusStore.data.first().asMap().keys.any { it.name == "gaveUp" }

    @Test fun failedAttemptFollowsUpWithAttemptBackoff() = runBlocking {
        install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.FAILED_ATTEMPT)))
        queued(attempts = 2)
        doWork()
        assertEquals(60L, delaySeconds(unfinished().single().id))
    }

    @Test fun failedAttemptWithNoQueuedItemUsesBaseDelay() {
        install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.FAILED_ATTEMPT)))
        doWork()
        assertEquals(30L, delaySeconds(unfinished().single().id))
    }

    @Test fun noNetworkFollowsUpImmediatelyWithCurrentConstraint() {
        install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.NO_NETWORK)))
        doWork()
        val id = unfinished().single().id
        assertEquals(0L, delaySeconds(id))
        assertEquals(NetworkType.UNMETERED, spec(id).constraints.requiredNetworkType)
    }

    @Test fun interruptedReturnsRetryAndEnqueuesNothing() {
        install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.INTERRUPTED)))
        assertEquals(ListenableWorker.Result.retry(), doWork())
        assertTrue(unfinished().isEmpty())
    }

    @Test fun busyEngineReturnsRetryWithoutCallingEngine() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val holder = dev.clipsync.work.EngineRunner { _, _ -> entered.complete(Unit); hold.await(); RunResult.DONE_ALL }
        val job = this.launch(kotlinx.coroutines.Dispatchers.IO) { holder.run(dev.clipsync.testing.FakeNetworkState()) { false } }
        try {
            withTimeout(5_000) { entered.await() }
            val g = install(TestAppGraph(stores))
            assertEquals(ListenableWorker.Result.retry(), doWork())
            assertFalse(g.calls.contains("engine"))
            assertTrue(unfinished().isEmpty())
        } finally {
            hold.complete(Unit); job.join()
        }
    }

    @Test fun flagDuringRunYieldsOneImmediateFollowUpWithCurrentConstraint() = runBlocking {
        val settings = stores.settingsRepository
        val engineRun = EngineRun { _, _ ->
            settings.setUploadNowActive(true)
            FollowUpGate.requestWhileRunning()
            RunResult.DONE_ALL
        }
        install(TestAppGraph(stores, engineRun = engineRun))
        doWork()
        val id = unfinished().single().id
        assertEquals(0L, delaySeconds(id))
        assertEquals(NetworkType.CONNECTED, spec(id).constraints.requiredNetworkType)
    }

    @Test fun flagDuringModeOffNoRoutePastWindowSkipsGiveUp() = runBlocking {
        val engineRun = EngineRun { _, _ -> FollowUpGate.requestWhileRunning(); RunResult.NO_ROUTE }
        val g = install(TestAppGraph(stores, clock = FakeClock(20 * min), engineRun = engineRun))
        g.status.markNoRouteSince(0)
        doWork()
        assertEquals(0L, delaySeconds(unfinished().single().id))
        assertFalse(giveUpMarked(g))
    }

    @Test fun gateIsClosedAfterSuccessAndAfterRetry() {
        install(TestAppGraph(stores))
        doWork()
        assertFalse(FollowUpGate.requestWhileRunning())
        AppGraphs.install(TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.INTERRUPTED)))
        doWork()
        assertFalse(FollowUpGate.requestWhileRunning())
    }

    @Test fun cancellingUniqueWorkMidFileMakesEngineReturnInterrupted() = runBlocking {
        val f = EngineFixture(stores).also { fixture = it }
        f.configure()
        val total = 20 * 1024 * 1024
        val itemId = f.enqueue("a.mp4", f.bytes(total))
        val midFile = CompletableDeferred<Unit>()
        val result = CompletableDeferred<RunResult>()
        var first = true
        val engineRun = EngineRun { n, s ->
            f.dao.onProgress = { b ->
                if (b > 0 && first) {
                    first = false
                    midFile.complete(Unit)
                    withTimeout(10_000) { while (!s()) delay(10) }
                }
            }
            f.engine(chunk = 64 * 1024).run(n, s).also { result.complete(it) }
        }
        install(TestAppGraph(stores, network = f.network, engineRun = engineRun))
        val req = UploadWork.request(UploadWorker::class.java, dev.clipsync.data.Settings())
        UploadWork.enqueue(wm, req, androidx.work.ExistingWorkPolicy.REPLACE).result.get()
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(req.id)
        withTimeout(20_000) { midFile.await() }
        wm.cancelUniqueWork(WorkNames.UPLOAD).result.get()
        assertEquals(RunResult.INTERRUPTED, withTimeout(20_000) { result.await() })
        assertEquals(ItemState.UPLOADING, stores.taggedItemDao.byId(itemId)!!.state)
        val part = f.remote("ep1", "a.mp4.part")
        assertTrue(Files.exists(part))
        assertTrue(Files.size(part) in 1 until total.toLong())
        assertFalse(Files.exists(f.remote("ep1", "a.mp4")))
        withTimeout(20_000) { while (infos().any { !it.state.isFinished }) delay(20) }
        delay(500)
        assertTrue(unfinished().isEmpty())
    }

    @Test fun stoppedWorkerReturnsRetryAndEnqueuesNothing() = runBlocking {
        lateinit var worker: UploadWorker
        val engineRun = EngineRun { _, _ -> worker.stop(androidx.work.WorkInfo.STOP_REASON_UNKNOWN); RunResult.NO_ROUTE }
        val g = install(TestAppGraph(stores, engineRun = engineRun))
        modeOn()
        worker = TestListenableWorkerBuilder<UploadWorker>(context).build()
        assertEquals(ListenableWorker.Result.retry(), worker.doWork())
        assertTrue(unfinished().isEmpty())
        assertEquals(0, g.status.retryStreak())
    }

    @Test fun requestAfterEngineReturnedYieldsExactlyOneFollowUp() = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        try {
            val settings = stores.settingsRepository
            val status = dev.clipsync.status.StatusRepository(
                stores.statusStore, stores.sessionDao, stores.taggedItemDao, settings, dev.clipsync.testing.FakeSyncStateSource(),
            )
            val scheduler = AndroidUploadScheduler(
                context, UploadWorker::class.java, {}, settings, status, dev.clipsync.testing.FakeNetworkState(), stores.sessionDao, scope,
            )
            var hookRuns = 0
            var engineDone = false
            val hooked = object : dev.clipsync.data.db.SessionDao by stores.sessionDao {
                override suspend fun all(): List<Session> {
                    if (engineDone && hookRuns++ == 0) {
                        scheduler.requestUpload()
                        scope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
                    }
                    return stores.sessionDao.all()
                }
            }
            install(TestAppGraph(stores, sessionDao = hooked, engineRun = EngineRun { _, _ -> engineDone = true; RunResult.DONE_ALL }))
            val req = UploadWork.request(UploadWorker::class.java, dev.clipsync.data.Settings())
            UploadWork.enqueue(wm, req, androidx.work.ExistingWorkPolicy.REPLACE).result.get()
            WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(req.id)
            withTimeout(20_000) {
                while (infos().firstOrNull { it.id == req.id }?.state != WorkInfo.State.SUCCEEDED) delay(20)
            }
            assertEquals(1, hookRuns)
            val follow = unfinished()
            assertEquals(1, follow.size)
            assertEquals(0L, delaySeconds(follow.single().id))
            assertFalse(FollowUpGate.requestWhileRunning())
        } finally {
            scope.cancel()
        }
    }

    private fun newScheduler(scope: CoroutineScope): AndroidUploadScheduler {
        val settings = stores.settingsRepository
        val status = StatusRepository(stores.statusStore, stores.sessionDao, stores.taggedItemDao, settings, FakeSyncStateSource())
        return AndroidUploadScheduler(context, UploadWorker::class.java, {}, settings, status, FakeNetworkState(), stores.sessionDao, scope)
    }

    private suspend fun CoroutineScope.drain() = coroutineContext[Job]!!.children.toList().forEach { it.join() }

    private fun stateOf(id: UUID) = wm.getWorkInfoById(id).get()?.state

    private suspend fun awaitNotRunning(id: UUID) =
        withTimeout(20_000) { while (stateOf(id) == WorkInfo.State.RUNNING) delay(20) }

    private fun assertOneImmediateFollowUp(original: UUID, network: NetworkType) {
        val open = unfinished()
        val listing = open.joinToString { "${it.id}=${it.state}" + if (it.id == original) " (original)" else "" }
        assertEquals("unfinished work (original=$original): $listing", 1, open.size)
        assertNotEquals(original, open.single().id)
        assertEquals(0L, delaySeconds(open.single().id))
        assertEquals(network, spec(open.single().id).constraints.requiredNetworkType)
    }

    @Test fun isUnfinishedIsTrueForEnqueuedRequest() = runBlocking {
        val req = UploadWork.request(UploadWorker::class.java, dev.clipsync.data.Settings(), delaySeconds = 3600)
        UploadWork.enqueue(wm, req, ExistingWorkPolicy.REPLACE).result.get()
        assertTrue(UploadWork.isUnfinished(wm, req.id))
    }

    @Test fun isUnfinishedIsFalseAfterCancel() = runBlocking {
        val req = UploadWork.request(UploadWorker::class.java, dev.clipsync.data.Settings(), delaySeconds = 3600)
        UploadWork.enqueue(wm, req, ExistingWorkPolicy.REPLACE).result.get()
        wm.cancelUniqueWork(WorkNames.UPLOAD).result.get()
        assertFalse(UploadWork.isUnfinished(wm, req.id))
    }

    @Test fun isUnfinishedIsFalseForUnknownId() = runBlocking {
        assertFalse(UploadWork.isUnfinished(wm, UUID.randomUUID()))
    }

    @Test fun uploadNowDuringRunThenInterruptedHandsOverWithCurrentConstraint() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val settings = stores.settingsRepository
            val scheduler = newScheduler(scope)
            val engineDone = CompletableDeferred<Unit>()
            val tookRequest = AtomicBoolean()
            val engineRun = EngineRun { _, _ ->
                settings.setUploadNowActive(true)
                scheduler.requiredNetworkChanged()
                scope.drain()
                tookRequest.set(UploadWork.state(wm) == UploadJobState.RUNNING && infos().size == 1)
                engineDone.complete(Unit)
                RunResult.INTERRUPTED
            }
            install(TestAppGraph(stores, engineRun = engineRun))
            val req = UploadWork.request(UploadWorker::class.java, settings.current())
            assertEquals(NetworkType.UNMETERED, req.workSpec.constraints.requiredNetworkType)
            UploadWork.enqueue(wm, req, ExistingWorkPolicy.REPLACE).result.get()
            WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(req.id)
            withTimeout(20_000) { engineDone.await() }
            awaitNotRunning(req.id)
            assertTrue("the running worker must keep the request without replacing itself", tookRequest.get())
            assertOneImmediateFollowUp(req.id, NetworkType.CONNECTED)
        } finally {
            scope.cancel()
        }
    }

    @Test fun busyEngineWithRequestHandsOverOneFollowUp() = runBlocking {
        val settings = stores.settingsRepository
        val hold = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val holder = EngineRunner { _, _ -> entered.complete(Unit); hold.await(); RunResult.DONE_ALL }
        val job = launch(Dispatchers.IO) { holder.run(FakeNetworkState()) { false } }
        try {
            withTimeout(5_000) { entered.await() }
            val reconciled = CompletableDeferred<Unit>()
            val reconcile: suspend () -> Int = {
                settings.setUploadNowActive(true)
                FollowUpGate.requestWhileRunning()
                reconciled.complete(Unit)
                0
            }
            install(TestAppGraph(stores, reconcileBody = reconcile))
            val req = UploadWork.request(UploadWorker::class.java, settings.current())
            UploadWork.enqueue(wm, req, ExistingWorkPolicy.REPLACE).result.get()
            WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(req.id)
            withTimeout(20_000) { reconciled.await() }
            awaitNotRunning(req.id)
            assertOneImmediateFollowUp(req.id, NetworkType.CONNECTED)
        } finally {
            hold.complete(Unit); job.join()
        }
    }

    @Test fun stopSyncDuringRunWithRequestLeavesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val scheduler = newScheduler(scope)
            val inEngine = CompletableDeferred<Unit>()
            install(TestAppGraph(stores, engineRun = EngineRun { _, stopped ->
                inEngine.complete(Unit)
                withTimeout(10_000) { while (!stopped()) delay(10) }
                RunResult.INTERRUPTED
            }))
            scheduler.requestUpload(); scope.drain()
            val original = infos().single().id
            WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(original)
            withTimeout(10_000) { inEngine.await() }
            scheduler.requiredNetworkChanged(); scope.drain()
            scheduler.stopSync(); scope.drain()
            withTimeout(20_000) { while (FollowUpGate.requestWhileRunning()) delay(25) }
            delay(300)
            assertTrue(unfinished().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test fun cancelledPredecessorDoesNotCloseSuccessorGate() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val scheduler = newScheduler(scope)
            val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
            val aInEngine = CompletableDeferred<Unit>()
            val aEngineReturned = CompletableDeferred<Unit>()
            val bInReconcile = CompletableDeferred<Unit>()
            val releaseB = CompletableDeferred<Unit>()
            val bInEngine = CompletableDeferred<Unit>()
            val releaseBEngine = CompletableDeferred<Unit>()
            val engineCalls = AtomicInteger()
            val reconcileCalls = AtomicInteger()
            val engineRun = EngineRun { _, stopped ->
                if (engineCalls.getAndIncrement() == 0) {
                    aInEngine.complete(Unit)
                    withTimeout(10_000) { while (!stopped()) delay(10) }
                    withTimeout(10_000) { bInReconcile.await() }
                    aEngineReturned.complete(Unit)
                    RunResult.INTERRUPTED
                } else {
                    bInEngine.complete(Unit); releaseBEngine.await(); RunResult.DONE_ALL
                }
            }
            val reconcile: suspend () -> Int = {
                if (reconcileCalls.getAndIncrement() == 1) { bInReconcile.complete(Unit); releaseB.await() }
                0
            }
            install(TestAppGraph(stores, engineRun = engineRun, reconcileBody = reconcile))
            scheduler.requestUpload(); scope.drain()
            val a = infos().single().id
            driver.setAllConstraintsMet(a)
            withTimeout(10_000) { aInEngine.await() }
            scheduler.stopSync(); scope.drain()
            scheduler.syncNow(); scope.drain()
            val b = infos().first { it.id != a }.id
            driver.setAllConstraintsMet(b)
            withTimeout(10_000) { bInReconcile.await() }
            withTimeout(10_000) { aEngineReturned.await() }
            // A's remaining exit work runs on a worker thread with no completion signal to await.
            delay(500)
            releaseB.complete(Unit)
            withTimeout(10_000) { bInEngine.await() }
            scheduler.requiredNetworkChanged(); scope.drain()
            assertEquals(WorkInfo.State.RUNNING, stateOf(b))
            assertEquals(listOf(b), unfinished().map { it.id })
            releaseBEngine.complete(Unit)
            withTimeoutOrNull(20_000) { while (unfinished().none { it.id != b }) delay(20) }
            awaitNotRunning(b)
            assertOneImmediateFollowUp(b, NetworkType.UNMETERED)
        } finally {
            scope.cancel()
        }
    }
}
