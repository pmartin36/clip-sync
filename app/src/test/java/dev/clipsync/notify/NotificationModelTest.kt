package dev.clipsync.notify

import dev.clipsync.core.FakeClock
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.NotificationAction
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationModelTest {
    private val copy = StatusCopy(Formatters(FakeClock(0L), ZoneOffset.UTC))
    private val up = CurrentUpload(1, "VID_1.mp4", "LAN")

    private fun view(
        on: Boolean, blocked: BlockedReason = BlockedReason.NONE, n: Int = 3, m: Int = 2,
        upload: CurrentUpload? = null, progress: Progress? = null, run: SyncRunState = SyncRunState.WAITING,
        start: Long? = 5000,
    ) = StatusView(
        StatusSnapshot(on, blocked, n, m, 0, upload, "p", start, ConnectionResult.NotYet, run, false),
        progress,
    )

    private fun model(v: StatusView) = NotificationModel.from(v, copy)!!

    @Test fun modeOnUploading() {
        val m = model(view(on = true, upload = up, progress = Progress(61, 100)))
        assertEquals("YouTube mode on · p", m.title)
        assertEquals("3 tagged · uploading VID_1.mp4 · 61% · LAN", m.text)
        assertEquals(Progress(61, 100), m.progress)
        assertEquals(listOf(NotificationAction.STOP, NotificationAction.UNTAG_LAST, NotificationAction.CHANGE_PROJECT), m.actions)
        assertEquals(listOf("Stop", "Untag last", "Change project"), m.actionLabels)
        assertEquals(5000L, m.whenMillis)
    }

    @Test fun modeOnUploadingBeforeFirstTick() =
        assertEquals(0, model(view(on = true, upload = up, progress = null)).progress?.percent)

    @Test fun modeOnNoRoute() {
        val m = model(view(on = true, blocked = BlockedReason.NO_ROUTE, m = 0))
        assertEquals("YouTube mode on · p", m.title)
        assertEquals("3 tagged · waiting for connection", m.text)
        assertNull(m.progress)
        assertEquals(listOf(NotificationAction.STOP, NotificationAction.UNTAG_LAST, NotificationAction.CHANGE_PROJECT), m.actions)
    }

    @Test fun modeOnPausedMobileData() {
        val m = model(view(on = true, blocked = BlockedReason.PAUSED_MOBILE_DATA, upload = up))
        assertEquals(listOf(NotificationAction.STOP, NotificationAction.UNTAG_LAST, NotificationAction.UPLOAD_NOW), m.actions)
        assertNull(m.progress)
    }

    @Test fun modeOnHostKeyChanged() {
        val m = model(view(on = true, blocked = BlockedReason.HOST_KEY_CHANGED, upload = up))
        assertEquals("Uploads stopped · p", m.title)
        assertEquals("Host key changed. Open settings to review.", m.text)
        assertEquals(listOf(NotificationAction.OPEN_SETTINGS, NotificationAction.STOP), m.actions)
        assertNull(m.progress)
    }

    @Test fun modeOffRunning() {
        val m = model(view(on = false, upload = up, progress = Progress(10, 100), run = SyncRunState.RUNNING, start = null))
        assertEquals("Finishing uploads · p", m.title)
        assertEquals(listOf(NotificationAction.STOP_SYNC), m.actions)
        assertEquals(Progress(10, 100), m.progress)
        assertNull(m.whenMillis)
    }

    @Test fun modeOffWaitingIsNull() = assertNull(NotificationModel.from(view(on = false, run = SyncRunState.WAITING), copy))
    @Test fun modeOffNoneIsNull() = assertNull(NotificationModel.from(view(on = false, run = SyncRunState.NONE), copy))
}
