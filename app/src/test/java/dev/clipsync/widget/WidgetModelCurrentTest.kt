package dev.clipsync.widget

import dev.clipsync.core.FakeClock
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ColorToken
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.WidgetAction
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.format.Formatters
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WidgetModelCurrentTest {
    @get:Rule val stores = TestStores()
    private val copy = StatusCopy(Formatters(FakeClock(0L), ZoneOffset.UTC))
    private val repo by lazy { StatusRepository(stores.statusStore, stores.sessionDao, stores.taggedItemDao, stores.settingsRepository, FakeSyncStateSource()) }

    private suspend fun seedPendingSession() {
        val sid = stores.sessionDao.insert(Session(project = "park-vlog", startedAt = 1, endedAt = null))
        stores.taggedItemDao.insertIgnore(
            TaggedItem(
                mediaStoreId = 1, contentUri = "content://m/1", displayName = "n1.mp4", sizeBytes = 100,
                dateAddedMillis = 1, mimeType = "video/mp4", durationMs = null, project = "park-vlog", sessionId = sid,
                state = ItemState.QUEUED, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
            ),
        )
    }

    @Test fun currentReturnsStateFiveWithoutRefresher() = runBlocking {
        seedPendingSession()
        repo.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
        val m = WidgetModel.current(repo, copy)
        assertTrue(m.modeOn)
        assertEquals(WidgetAction.UPLOAD_NOW, m.action)
        assertEquals(ColorToken.WARNING, m.column.main.color)
        assertNull(m.progressPercent)
    }

    @Test fun currentEqualsFromOfFirstView() = runBlocking {
        seedPendingSession()
        repo.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
        assertEquals(WidgetModel.from(repo.view.first(), copy), WidgetModel.current(repo, copy))
    }

    @Test fun followEmitsNewModelWhenBlockedReasonChanges() = runBlocking {
        seedPendingSession()
        val seen = withTimeoutOrNull(5000) {
            val flow = WidgetModel.follow(repo.view, copy)
            val first = flow.first()
            repo.setBlocked(BlockedReason.HOST_KEY_CHANGED)
            val all = flow.take(1).toList()
            first to all.single()
        }!!
        assertEquals(WidgetAction.OPEN_SETTINGS, seen.second.action)
    }

    @Test fun followSkipsProgressWithinSameStep() = runBlocking {
        seedPendingSession()
        repo.setUploading(CurrentUpload(1, "n1.mp4", "LAN"))
        repo.setProgress(61, 100)
        val emitted = mutableListOf<WidgetModel>()
        val job = CoroutineScope(Dispatchers.Default).launch {
            WidgetModel.follow(repo.view, copy).collect { synchronized(emitted) { emitted += it } }
        }
        try {
            awaitSize(emitted, 1)
            repo.setProgress(65, 100)
            delay(300)
            assertEquals(1, emitted.size)
            repo.setProgress(72, 100)
            awaitSize(emitted, 2)
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitSize(list: List<WidgetModel>, n: Int) {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            if (synchronized(list) { list.size } >= n) return
            delay(20)
        }
        assertTrue("expected $n emissions, saw ${list.size}", false)
    }

    @Test fun provideGlanceReadsCurrentModelAndFollowsUpdates() {
        val file = File("src/main/java/dev/clipsync/widget/ClipWidgetReceiver.kt")
        val code = SourceScan.codeOnly(file.readText())
        val body = code.substring(code.indexOf("fun provideGlance"))
        assertTrue(body.contains("WidgetModel.current("))
        assertTrue(body.contains("collectAsState("))
    }
}
