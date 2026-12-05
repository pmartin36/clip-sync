package dev.clipsync.commands

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.core.FakeClock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.FakeUploadScheduler.Call
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.work.ModeEnforcerRegistry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class CommandReceiverTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(10_000_000L)
    private val modeScheduler = FakeModeScheduler()
    private val upload = FakeUploadScheduler()
    private val app: android.app.Application get() = ApplicationProvider.getApplicationContext()

    @After fun tearDown() { CommandsGraph.reset(); ModeEnforcerRegistry.reset() }

    private fun install() {
        val graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        CommandsGraph.install(
            Commands(
                graph.modeController, modeScheduler, upload, graph.untag, stores.settingsRepository, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
    }

    private fun send(action: String): CommandReceiver {
        val receiver = CommandReceiver()
        app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(action).setPackage(app.packageName))
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(shadowOf(receiver).originalPendingResult).future.get(5, TimeUnit.SECONDS)
        return receiver
    }

    private fun sessions() = runBlocking { stores.sessionDao.all() }
    private fun openSession() = runBlocking {
        stores.settingsRepository.setCurrentProject(ProjectName.parse("p")!!)
        stores.settingsRepository.setAutoOffDelay(AutoOffDelay.NEVER)
        stores.sessionDao.insert(Session(project = "p", startedAt = 1, endedAt = null))
    }

    private fun noActivityStarted() = assertNull(shadowOf(app).nextStartedActivity)

    @Test fun startModeOpensSession() {
        install()
        runBlocking { stores.settingsRepository.setCurrentProject(ProjectName.parse("p")!!) }
        send(CommandActions.START_MODE)
        assertEquals(1, sessions().size)
        assertTrue(modeScheduler.calls.any { it is ModeCall.Started })
        noActivityStarted()
    }

    @Test fun stopModeClosesSession() {
        install()
        openSession()
        send(CommandActions.STOP_MODE)
        assertTrue(sessions().single().endedAt != null)
        assertEquals(ModeCall.Stopped, modeScheduler.calls.last())
        noActivityStarted()
    }

    @Test fun syncCallsSyncNow() {
        install()
        send(CommandActions.SYNC)
        assertEquals(listOf(Call.SYNC_NOW), upload.calls)
        noActivityStarted()
    }

    @Test fun stopSyncCallsStopSync() {
        install()
        send(CommandActions.STOP_SYNC)
        assertEquals(listOf(Call.STOP_SYNC), upload.calls)
        noActivityStarted()
    }

    @Test fun untagLastRemovesNewestItem() {
        install()
        val id = openSession()
        runBlocking {
            stores.taggedItemDao.insertIgnore(
                TaggedItem(
                    mediaStoreId = 7, contentUri = "content://m/7", displayName = "n7.mp4", sizeBytes = 1,
                    dateAddedMillis = 7, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = id,
                    state = ItemState.QUEUED, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
                ),
            )
        }
        send(CommandActions.UNTAG_LAST)
        assertNull(runBlocking { stores.taggedItemDao.byMediaStoreId(7) })
        noActivityStarted()
    }

    @Test fun uploadNowSetsFlagAndNotifiesNetwork() {
        install()
        send(CommandActions.UPLOAD_NOW)
        assertTrue(runBlocking { stores.settingsRepository.current().uploadNowActive })
        assertEquals(listOf(Call.REQUIRED_NETWORK_CHANGED), upload.calls)
        noActivityStarted()
    }
}
