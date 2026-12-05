package dev.clipsync.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.clipsync.data.Settings
import dev.clipsync.data.db.Session
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeNetworkState
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.TestStores
import dev.clipsync.upload.EngineFixture
import dev.clipsync.upload.NetworkState
import dev.clipsync.status.BlockedReason
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class SuspendStubWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        started.complete(Unit)
        release.await()
        return Result.success()
    }
    companion object {
        @Volatile var started = CompletableDeferred<Unit>()
        @Volatile var release = CompletableDeferred<Unit>()
    }
}

@RunWith(RobolectricTestRunner::class)
class AndroidUploadSchedulerTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var wm: WorkManager
    private lateinit var scope: CoroutineScope
    private var fixture: EngineFixture? = null
    private val eligibilityCalls = CopyOnWriteArrayList<NetworkState>()
    private val network = FakeNetworkState()

    @Before fun setUp() {
        SuspendStubWorker.started = CompletableDeferred()
        SuspendStubWorker.release = CompletableDeferred()
        FollowUpGate.closeAndConsume(FollowUpGate.open())
        val config = Configuration.Builder().setExecutor(Executors.newCachedThreadPool()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        wm = WorkManager.getInstance(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After fun tearDown() {
        SuspendStubWorker.release.complete(Unit)
        FollowUpGate.closeAndConsume(FollowUpGate.open())
        scope.cancel()
        fixture?.close()
    }

    private val status by lazy {
        StatusRepository(stores.statusStore, stores.sessionDao, stores.taggedItemDao, stores.settingsRepository, FakeSyncStateSource())
    }

    private fun scheduler(
        worker: Class<out androidx.work.ListenableWorker> = StubUploadWorker::class.java,
        evaluate: suspend (NetworkState) -> Unit = { eligibilityCalls.add(it) },
        net: NetworkState = network,
    ) = AndroidUploadScheduler(context, worker, evaluate, stores.settingsRepository, status, net, stores.sessionDao, scope)

    private fun settle() = runBlocking { scope.coroutineContext.job.children.toList().joinAll() }

    private fun infos() = wm.getWorkInfosForUniqueWork(WorkNames.UPLOAD).get()
    private fun active() = infos().filter { !it.state.isFinished }
    private fun spec(id: UUID) = WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(id.toString())!!

    private fun preEnqueue(delay: Long = 300, settings: Settings = Settings(), worker: Class<out androidx.work.ListenableWorker> = StubUploadWorker::class.java): UUID {
        val r = UploadWork.request(worker, settings, delay)
        UploadWork.enqueue(wm, r, ExistingWorkPolicy.REPLACE).result.get()
        return r.id
    }

    private fun startRunning(): UUID {
        val r = UploadWork.request(SuspendStubWorker::class.java, Settings())
        UploadWork.enqueue(wm, r, ExistingWorkPolicy.KEEP).result.get()
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(r.id)
        runBlocking { withTimeout(10_000) { SuspendStubWorker.started.await() } }
        return r.id
    }

    private fun state(id: UUID) = infos().firstOrNull { it.id == id }?.state

    @Test fun newWorkNoneEnqueuesOne() {
        scheduler().requestUpload(); settle()
        val a = active()
        assertEquals(1, a.size)
        assertEquals(WorkInfo.State.ENQUEUED, a[0].state)
        assertEquals(NetworkType.UNMETERED, a[0].constraints.requiredNetworkType)
        assertFalse(spec(a[0].id).expedited)
    }

    @Test fun newWorkWaitingKeepsExisting() {
        val a = preEnqueue()
        scheduler().requestUpload(); settle()
        assertEquals(listOf(a), active().map { it.id })
    }

    @Test fun newWorkRunningGateOpenSetsFlagWithoutCancelling() {
        val running = startRunning(); val gate = FollowUpGate.open()
        scheduler().requestUpload(); settle()
        assertEquals(listOf(running), infos().map { it.id })
        assertEquals(WorkInfo.State.RUNNING, state(running))
        assertTrue(FollowUpGate.closeAndConsume(gate))
        SuspendStubWorker.release.complete(Unit)
        runBlocking { withTimeout(10_000) { while (state(running) != WorkInfo.State.SUCCEEDED) delay(20) } }
    }

    @Test fun newWorkRunningGateClosedAppendsOne() {
        val running = startRunning()
        scheduler().requestUpload(); settle()
        val all = infos()
        assertEquals(2, all.size)
        assertEquals(WorkInfo.State.RUNNING, state(running))
        assertEquals(WorkInfo.State.BLOCKED, all.first { it.id != running }.state)
        assertFalse(FollowUpGate.requestWhileRunning())
    }

    @Test fun manualSyncNoneEnqueuesExpedited() {
        scheduler().syncNow(); settle()
        val a = active()
        assertEquals(1, a.size)
        assertTrue(spec(a[0].id).expedited)
    }

    @Test fun manualSyncWaitingReplacesWithExpeditedThatRunsImmediately() {
        val a = preEnqueue()
        scheduler().syncNow(); settle()
        val now = active()
        assertEquals(1, now.size)
        val b = now[0].id
        assertNotEquals(a, b)
        assertTrue(spec(b).expedited)
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(b)
        runBlocking { withTimeout(10_000) { while (state(b) != WorkInfo.State.SUCCEEDED) delay(20) } }
    }

    @Test fun manualSyncRunningGateOpenSetsFlagWithoutCancelling() {
        val running = startRunning(); val gate = FollowUpGate.open()
        scheduler().syncNow(); settle()
        assertEquals(listOf(running), infos().map { it.id })
        assertEquals(WorkInfo.State.RUNNING, state(running))
        assertTrue(FollowUpGate.closeAndConsume(gate))
    }

    @Test fun manualSyncRunningGateClosedAppendsNormal() {
        val running = startRunning()
        scheduler().syncNow(); settle()
        val appended = infos().first { it.id != running }
        assertEquals(WorkInfo.State.RUNNING, state(running))
        assertEquals(WorkInfo.State.BLOCKED, appended.state)
        assertFalse(spec(appended.id).expedited)
    }

    @Test fun networkChangedNoneUsesCurrentConstraint() {
        runBlocking { stores.settingsRepository.setUploadNowActive(true) }
        scheduler().requiredNetworkChanged(); settle()
        val a = active()
        assertEquals(1, a.size)
        assertEquals(NetworkType.CONNECTED, a[0].constraints.requiredNetworkType)
    }

    @Test fun networkChangedWaitingReplacesConstraint() {
        val a = preEnqueue()
        runBlocking { stores.settingsRepository.setUploadNowActive(true) }
        scheduler().requiredNetworkChanged(); settle()
        val now = active()
        assertEquals(1, now.size)
        assertNotEquals(a, now[0].id)
        assertEquals(NetworkType.CONNECTED, now[0].constraints.requiredNetworkType)
        assertFalse(spec(now[0].id).expedited)
    }

    @Test fun networkChangedRunningGateOpenSetsFlagWithoutCancelling() {
        val running = startRunning(); val gate = FollowUpGate.open()
        scheduler().requiredNetworkChanged(); settle()
        assertEquals(listOf(running), infos().map { it.id })
        assertEquals(WorkInfo.State.RUNNING, state(running))
        assertTrue(FollowUpGate.closeAndConsume(gate))
    }

    @Test fun networkChangedRunningGateClosedReplacesChain() {
        val running = startRunning()
        runBlocking { stores.settingsRepository.setUploadNowActive(true) }
        scheduler().requiredNetworkChanged(); settle()
        val a = active()
        assertEquals(1, a.size)
        assertNotEquals(running, a[0].id)
        assertEquals(NetworkType.CONNECTED, a[0].constraints.requiredNetworkType)
    }

    @Test fun everyCallEvaluatesEligibilityFirstWithInjectedNetwork() {
        val seenWork = CopyOnWriteArrayList<Int>()
        val s = scheduler(evaluate = { eligibilityCalls.add(it); seenWork.add(infos().size) })
        s.requestUpload(); settle()
        assertEquals(listOf<NetworkState>(network), eligibilityCalls.toList())
        assertEquals(listOf(0), seenWork.toList())
        s.syncNow(); settle()
        s.requiredNetworkChanged(); settle()
        assertEquals(3, eligibilityCalls.size)
        assertTrue(eligibilityCalls.all { it === network })
    }

    @Test fun requestUploadPersistsPausedMobileData() {
        val f = EngineFixture(stores).also { fixture = it }
        runBlocking {
            f.configure(); f.enqueue("a.mp4", f.bytes(100)); f.network.metered = true
        }
        scheduler(evaluate = { f.engine().evaluateEligibility(it) }, net = f.network).requestUpload(); settle()
        assertEquals(BlockedReason.PAUSED_MOBILE_DATA, runBlocking { f.status.status.first().blockedReason })
    }

    @Test fun syncNowClearsGiveUp() {
        runBlocking { status.markNoRouteSince(1); status.markGaveUp() }
        scheduler().syncNow(); settle()
        assertFalse(runBlocking { status.status.first().gaveUp })
        assertNull(runBlocking { status.noRouteSince() })
    }

    @Test fun stopSyncCancelsWhenNoSession() {
        preEnqueue()
        scheduler().stopSync(); settle()
        assertTrue(active().isEmpty())
    }

    @Test fun stopSyncCancelsRunningWhenNoSession() {
        val running = startRunning()
        scheduler().stopSync(); settle()
        runBlocking { withTimeout(10_000) { while (state(running) != WorkInfo.State.CANCELLED) delay(20) } }
    }

    @Test fun stopSyncKeepsWorkDuringSession() {
        val a = preEnqueue()
        runBlocking { stores.sessionDao.insert(Session(project = "p", startedAt = 1, endedAt = null)) }
        scheduler().stopSync(); settle()
        assertEquals(WorkInfo.State.ENQUEUED, state(a))
    }

    @Test fun concurrentSyncNowIsSerialized() {
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val s = scheduler(evaluate = {
            val n = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { m -> maxOf(m, n) }
            delay(50)
            inFlight.decrementAndGet()
        })
        s.syncNow(); s.syncNow(); settle()
        assertEquals(1, maxInFlight.get())
        val a = active()
        assertEquals(1, a.size)
        assertTrue(spec(a[0].id).expedited)
    }

    @Test fun createUsesUploadWorker() {
        AndroidUploadScheduler.create(
            context, { eligibilityCalls.add(it) }, stores.settingsRepository, status, network, stores.sessionDao, scope,
        ).requestUpload()
        settle()
        assertEquals(UploadWorker::class.java.name, active().single().workerClassName)
    }
}
