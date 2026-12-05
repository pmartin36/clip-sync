package dev.clipsync.debug

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.SyncRunState
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.FakeUploadScheduler.Call
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.work.ModeEnforcerRegistry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class DebugStateReceiverTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(10_000_000L)
    private val modeScheduler = FakeModeScheduler()
    private val upload = FakeUploadScheduler()
    private val syncState = FakeSyncStateSource()
    private val app: android.app.Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var graph: TestAppGraph

    @Before fun setUp() {
        graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload, syncState = syncState)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, modeScheduler, upload, graph.untag, stores.settingsRepository, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
    }

    @After fun tearDown() { AppGraphs.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset() }

    private fun send(configure: Intent.() -> Unit = {}) {
        val action = "dev.clipsync.test.SET_STATE"
        val receiver = DebugStateReceiver()
        app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(action).setPackage(app.packageName).apply(configure))
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(shadowOf(receiver).originalPendingResult).future.get(5, TimeUnit.SECONDS)
    }

    private fun logs() = ShadowLog.getLogsForTag("ClipSyncDebug").map { it.msg }
    private fun settings() = runBlocking { stores.settingsRepository.current() }
    private fun snapshot() = runBlocking { graph.status.status.first() }

    private fun item(id: Long, dateAdded: Long) = TaggedItem(
        mediaStoreId = id, contentUri = "content://m/$id", displayName = "n$id.mp4", sizeBytes = 1,
        dateAddedMillis = dateAdded, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = null,
        state = ItemState.QUEUED, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
    )

    private fun openSession() = runBlocking {
        stores.settingsRepository.setCurrentProject(ProjectName.parse("p")!!)
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.NEVER)
        stores.sessionDao.insert(Session(project = "p", startedAt = 1, endedAt = null))
    }

    @Test fun cfgExtrasWriteSettings() {
        send {
            putExtra("cfgUser", "bob"); putExtra("cfgPort", "2222"); putExtra("cfgFolder", "/srv/v")
            putExtra("cfgAddrLabel", "home,work"); putExtra("cfgAddrHost", "127.0.0.1,10.0.0.2")
            putExtra("cfgProject", "demo")
        }
        val s = settings()
        assertEquals("bob", s.username)
        assertEquals(2222, s.port)
        assertEquals("/srv/v", s.projectsFolder)
        assertEquals(listOf(Address("home", "127.0.0.1"), Address("work", "10.0.0.2")), s.addresses)
        assertEquals(ProjectName.parse("demo"), s.currentProject)
    }

    @Test fun intPortExtraIsAccepted() {
        send { putExtra("cfgPort", 2222) }
        assertEquals(2222, settings().port)
    }

    @Test fun booleanDumpKeyExtraIsAccepted() {
        send { putExtra("dumpKey", true) }
        assertTrue(logs().any { it.startsWith("PUBKEY ssh-ed25519 ") })
    }

    @Test fun invalidProjectLeavesCurrentUnchanged() {
        send { putExtra("cfgProject", "a/b") }
        assertEquals(null, settings().currentProject)
    }

    @Test fun projectAndModeOnInOneBroadcastStartsOnNewProject() {
        send { putExtra("cfgProject", "p"); putExtra("mode", "on") }
        assertEquals("p", runBlocking { stores.sessionDao.all() }.single().project)
        assertTrue(modeScheduler.calls.any { it is ModeCall.Started })
    }

    @Test fun modeOffStopsSession() {
        openSession()
        send { putExtra("mode", "off") }
        assertTrue(runBlocking { stores.sessionDao.all() }.single().endedAt != null)
        assertEquals(ModeCall.Stopped, modeScheduler.calls.last())
    }

    @Test fun syncCallsSyncNowOnce() {
        send { putExtra("sync", "true") }
        assertEquals(listOf(Call.SYNC_NOW), upload.calls)
    }

    @Test fun reasonSetsBlocked() {
        send { putExtra("reason", "NO_ROUTE") }
        assertEquals(BlockedReason.NO_ROUTE, snapshot().blockedReason)
    }

    @Test fun unknownReasonLeavesNone() {
        send { putExtra("reason", "BOGUS") }
        assertEquals(BlockedReason.NONE, snapshot().blockedReason)
    }

    @Test fun failNewestMarksNewestFailed() {
        runBlocking {
            stores.taggedItemDao.insertIgnore(item(1, 100))
            stores.taggedItemDao.insertIgnore(item(2, 200))
        }
        send { putExtra("failNewest", "true") }
        val newest = runBlocking { stores.taggedItemDao.byMediaStoreId(2) }!!
        assertEquals(ItemState.FAILED, newest.state)
        assertEquals(5, newest.attempts)
        assertEquals("debug", newest.lastError)
        assertEquals(ItemState.QUEUED, runBlocking { stores.taggedItemDao.byMediaStoreId(1) }!!.state)
    }

    @Test fun failNewestWithNoItemsStillFinishes() {
        send { putExtra("failNewest", "true") }
    }

    @Test fun forceGiveUpSetsFlag() {
        send { putExtra("forceGiveUp", "true") }
        assertTrue(snapshot().gaveUp)
    }

    @Test fun dumpKeyLogsPublicKey() {
        send { putExtra("dumpKey", "true") }
        assertEquals(true, logs().contains("PUBKEY " + graph.identity.publicKeyLine()))
    }

    @Test fun dumpStatusLogsStatusAndJob() {
        syncState.set(SyncRunState.RUNNING)
        send { putExtra("dumpStatus", "true") }
        val expected = graph.statusCopy.statusLine(runBlocking { graph.status.view.first() }).text
        assertTrue(logs().contains("STATUS $expected"))
        assertTrue(logs().contains("JOB RUNNING"))
    }

    @Test fun dumpStatusRunsAfterForcedStates() {
        send { putExtra("dumpStatus", "true"); putExtra("forceGiveUp", "true"); putExtra("reason", "NO_ROUTE") }
        val expected = graph.statusCopy.statusLine(runBlocking { graph.status.view.first() }).text
        assertTrue(logs().contains("STATUS $expected"))
    }

    @Test fun broadcastWithNoExtrasFinishes() {
        send()
    }
}
