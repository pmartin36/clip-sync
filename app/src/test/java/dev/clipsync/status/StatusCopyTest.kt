package dev.clipsync.status

import dev.clipsync.core.FakeClock
import dev.clipsync.data.db.ItemState
import dev.clipsync.status.BlockedReason.*
import dev.clipsync.status.ColorToken.*
import dev.clipsync.status.NotificationAction.*
import dev.clipsync.ui.format.Formatters
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class StatusCopyTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val copy = StatusCopy(Formatters(FakeClock(0L), zone))
    private val up = CurrentUpload(1, "VID_20261204_143655.mp4", "LAN")

    private fun view(
        on: Boolean = false, blocked: BlockedReason = NONE, n: Int = 0, m: Int = 0, k: Int = 0,
        upload: CurrentUpload? = null, pct: Int? = null, project: String? = "ep3", start: Long? = null,
        conn: ConnectionResult = ConnectionResult.NotYet, run: SyncRunState = SyncRunState.WAITING, gaveUp: Boolean = false,
    ) = StatusView(
        StatusSnapshot(on, blocked, n, m, k, upload, project, start, conn, run, gaveUp),
        pct?.let { Progress(it.toLong(), 100L) },
    )

    private fun line(v: StatusView, text: String, color: ColorToken) = assertEquals(StatusText(text, color), copy.statusLine(v))

    @Test fun notReachableNever() = assertEquals(StatusText("Editing machine not reachable", WARNING), copy.notReachable(null))
    @Test fun notReachableLastListed() = assertEquals(
        StatusText("Editing machine not reachable · last listed 5 min ago", WARNING),
        StatusCopy(Formatters(FakeClock(10 * 60_000L), zone)).notReachable(5 * 60_000L),
    )

    @Test fun hostKeyChangedText() = assertEquals(StatusText("Host key changed", DANGER), copy.hostKeyChanged())

    @Test fun ruleHostKey() = line(view(on = true, blocked = HOST_KEY_CHANGED, n = 2, m = 3, upload = up, pct = 5), "Uploads stopped · host key changed", DANGER)
    @Test fun rulePausedMobile() = line(view(blocked = PAUSED_MOBILE_DATA, m = 4, upload = up), "4 clips paused · on mobile data", WARNING)
    @Test fun ruleOnUploading() = line(view(on = true, n = 3, m = 2, upload = up, pct = 42), "3 tagged · uploading 42% · LAN", ACCENT)
    @Test fun ruleOffUploading() = line(view(m = 2, upload = up, pct = 42), "2 left · 42% · LAN", ACCENT)
    @Test fun ruleOnNoRoute() = line(view(on = true, blocked = NO_ROUTE, n = 3, m = 2), "3 tagged · waiting for connection", WARNING)
    @Test fun ruleOffTapToSyncNoSync() = line(view(m = 5, run = SyncRunState.NONE), "5 clips waiting · tap to sync", WARNING)
    @Test fun ruleOffTapToSyncGaveUp() = line(view(m = 5, run = SyncRunState.WAITING, gaveUp = true), "5 clips waiting · tap to sync", WARNING)
    @Test fun ruleOffNoRoute() = line(view(blocked = NO_ROUTE, m = 5, run = SyncRunState.WAITING), "5 left · waiting for connection", WARNING)
    @Test fun ruleOnQueued() = line(view(on = true, n = 3, m = 2), "3 tagged · 2 queued", MUTED)
    @Test fun ruleOffQueued() = line(view(m = 2, run = SyncRunState.WAITING), "2 queued", MUTED)
    @Test fun ruleOnFailed() = line(view(on = true, n = 3, k = 2), "3 tagged · 2 failed", DANGER)
    @Test fun ruleOffFailed() = line(view(k = 2), "2 failed", DANGER)
    @Test fun ruleOnAllUploaded() = line(view(on = true, n = 3), "3 tagged · all uploaded", MUTED)
    @Test fun ruleOffAllUploaded() = line(view(), "All clips uploaded", MUTED)

    @Test fun visibleModeOn() = assertEquals(true, copy.notificationVisible(view(on = true)))
    @Test fun visibleOffRunning() = assertEquals(true, copy.notificationVisible(view(run = SyncRunState.RUNNING)))
    @Test fun hiddenOffWaiting() = assertEquals(false, copy.notificationVisible(view(run = SyncRunState.WAITING)))
    @Test fun hiddenOffNone() = assertEquals(false, copy.notificationVisible(view(run = SyncRunState.NONE)))

    @Test fun titleHostKey() = assertEquals("Uploads stopped · ep3", copy.notificationTitle(view(on = true, blocked = HOST_KEY_CHANGED)))
    @Test fun titleModeOn() = assertEquals("YouTube mode on · ep3", copy.notificationTitle(view(on = true)))
    @Test fun titleFinishing() = assertEquals("Finishing uploads · ep3", copy.notificationTitle(view(run = SyncRunState.RUNNING)))

    @Test fun textHostKey() = assertEquals("Host key changed. Open settings to review.", copy.notificationText(view(on = true, blocked = HOST_KEY_CHANGED)))
    @Test fun textUploadingNamesFile() = assertEquals(
        "3 tagged · uploading VID_20261204_143655.mp4 · 42% · LAN",
        copy.notificationText(view(on = true, n = 3, upload = up, pct = 42)),
    )
    @Test fun textOtherwiseStatusLine() = assertEquals("3 tagged · 2 queued", copy.notificationText(view(on = true, n = 3, m = 2)))

    @Test fun actionsHostKey() = assertEquals(listOf(OPEN_SETTINGS, STOP), copy.notificationActions(view(on = true, blocked = HOST_KEY_CHANGED)))
    @Test fun actionsPaused() = assertEquals(listOf(STOP, UNTAG_LAST, UPLOAD_NOW), copy.notificationActions(view(on = true, blocked = PAUSED_MOBILE_DATA)))
    @Test fun actionsModeOn() = assertEquals(listOf(STOP, UNTAG_LAST, CHANGE_PROJECT), copy.notificationActions(view(on = true)))
    @Test fun actionsOffRunning() = assertEquals(listOf(STOP_SYNC), copy.notificationActions(view(run = SyncRunState.RUNNING)))

    @Test fun labelStop() = assertEquals("Stop", copy.actionLabel(STOP))
    @Test fun labelUntag() = assertEquals("Untag last", copy.actionLabel(UNTAG_LAST))
    @Test fun labelChange() = assertEquals("Change project", copy.actionLabel(CHANGE_PROJECT))
    @Test fun labelUploadNow() = assertEquals("Upload now", copy.actionLabel(UPLOAD_NOW))
    @Test fun labelOpenSettings() = assertEquals("Open settings", copy.actionLabel(OPEN_SETTINGS))
    @Test fun labelStopSync() = assertEquals("Stop sync", copy.actionLabel(STOP_SYNC))

    private fun pill(v: StatusView, text: String, color: ColorToken) = assertEquals(StatusText(text, color), copy.pill(v))
    @Test fun pillHostKey() = pill(view(blocked = HOST_KEY_CHANGED), "Host key changed", DANGER)
    @Test fun pillPaused() = pill(view(blocked = PAUSED_MOBILE_DATA), "Paused · mobile data", WARNING)
    @Test fun pillNoRoute() = pill(view(blocked = NO_ROUTE), "Waiting for connection", WARNING)
    @Test fun pillConnected() = pill(view(conn = ConnectionResult.Connected("LAN")), "Connected · LAN", ACCENT)
    @Test fun pillFailed() = pill(view(conn = ConnectionResult.Failed), "Not connected", MUTED)
    @Test fun pillNotYet() = pill(view(), "Not connected yet", MUTED)
    @Test fun pillHostKeyBeatsConnected() = pill(view(blocked = HOST_KEY_CHANGED, conn = ConnectionResult.Connected("LAN")), "Host key changed", DANGER)
    @Test fun pillPausedBeatsNoRoute() = pill(view(blocked = PAUSED_MOBILE_DATA, conn = ConnectionResult.Connected("LAN")), "Paused · mobile data", WARNING)

    private fun row(state: ItemState, text: String, color: ColorToken, pct: Int? = null, route: String? = null, remote: Boolean = false) =
        assertEquals(StatusText(text, color), copy.rowLabel(state, pct?.let { Progress(it.toLong(), 100L) }, route, remote))
    @Test fun rowQueued() = row(ItemState.QUEUED, "Queued", MUTED)
    @Test fun rowUploading() = row(ItemState.UPLOADING, "Uploading 42% · LAN", ACCENT, pct = 42, route = "LAN")
    @Test fun rowDone() = row(ItemState.DONE, "On editing machine", SUCCESS)
    @Test fun rowFailed() = row(ItemState.FAILED, "Failed · tap to retry", DANGER)
    @Test fun rowRemoteOnly() = row(ItemState.DONE, "Only on editing machine", MUTED, remote = true)

    private fun action(v: StatusView, expected: WidgetAction) = assertEquals(expected, copy.widgetAction(v))
    @Test fun widgetHostKeyModeOn() = action(view(on = true, blocked = HOST_KEY_CHANGED, n = 1), WidgetAction.OPEN_SETTINGS)
    @Test fun widgetHostKeyModeOff() = action(view(blocked = HOST_KEY_CHANGED, m = 4, run = SyncRunState.NONE), WidgetAction.OPEN_SETTINGS)
    @Test fun widgetPausedModeOn() = action(view(on = true, blocked = PAUSED_MOBILE_DATA, m = 3), WidgetAction.UPLOAD_NOW)
    @Test fun widgetPausedModeOff() = action(view(blocked = PAUSED_MOBILE_DATA, m = 3), WidgetAction.UPLOAD_NOW)
    @Test fun widgetModeOnUploadingIsNone() = action(view(on = true, n = 3, upload = up, pct = 10), WidgetAction.NONE)
    @Test fun widgetModeOnNoRouteIsNone() = action(view(on = true, blocked = NO_ROUTE, n = 3), WidgetAction.NONE)
    @Test fun widgetModeOnQueuedIsNone() = action(view(on = true, n = 3, m = 2), WidgetAction.NONE)
    @Test fun widgetModeOnFailedIsNone() = action(view(on = true, n = 3, k = 1), WidgetAction.NONE)
    @Test fun widgetModeOnAllUploadedIsNone() = action(view(on = true, n = 3), WidgetAction.NONE)
    @Test fun widgetSyncRunNone() = action(view(m = 5, run = SyncRunState.NONE), WidgetAction.SYNC)
    @Test fun widgetSyncGaveUp() = action(view(m = 5, run = SyncRunState.WAITING, gaveUp = true), WidgetAction.SYNC)
    @Test fun widgetOffIdleIsNone() = action(view(), WidgetAction.NONE)
    @Test fun widgetOffUploadingIsNone() = action(view(m = 2, upload = up, pct = 24), WidgetAction.NONE)
    @Test fun widgetOffQueuedWaitingIsNone() = action(view(m = 2, run = SyncRunState.WAITING), WidgetAction.NONE)
    @Test fun widgetOffNoRouteIsNone() = action(view(blocked = NO_ROUTE, m = 5, run = SyncRunState.WAITING), WidgetAction.NONE)
    @Test fun widgetOffFailedIsNone() = action(view(k = 2), WidgetAction.NONE)

    private fun column(v: StatusView, main: StatusText, sub: StatusText?, pct: Int? = null, dot: Boolean = false, check: Boolean = false) =
        assertEquals(StatusColumn(main, sub, pct, dot, check), copy.statusColumn(v))
    @Test fun columnHostKey() = column(view(on = true, blocked = HOST_KEY_CHANGED, n = 2, upload = up, pct = 5), StatusText("Stopped", DANGER), StatusText("Host key changed", MUTED))
    @Test fun columnPaused() = column(view(blocked = PAUSED_MOBILE_DATA, m = 4, upload = up), StatusText("4 paused", WARNING), StatusText("Tap to upload", MUTED))
    @Test fun columnOnUploading() = column(view(on = true, n = 3, m = 2, upload = up, pct = 42), StatusText("3 tagged", TEXT), null, pct = 42, dot = true)
    @Test fun columnOffUploading() = column(view(m = 2, upload = up, pct = 42), StatusText("2 queued", TEXT), null, pct = 42)
    @Test fun columnUploadWithoutProgressIsZero() = column(view(m = 2, upload = up), StatusText("2 queued", TEXT), null, pct = 0)
    @Test fun columnOnNoRoute() = column(view(on = true, blocked = NO_ROUTE, n = 3, m = 2), StatusText("3 tagged", TEXT), StatusText("No connection", WARNING), dot = true)
    @Test fun columnTapToSync() = column(view(m = 5, run = SyncRunState.NONE), StatusText("5 waiting", WARNING), StatusText("Tap to sync", MUTED))
    @Test fun columnTapToSyncGaveUp() = column(view(m = 5, gaveUp = true), StatusText("5 waiting", WARNING), StatusText("Tap to sync", MUTED))
    @Test fun columnOffNoRoute() = column(view(blocked = NO_ROUTE, m = 5), StatusText("5 queued", TEXT), StatusText("No connection", WARNING))
    @Test fun columnOnQueued() = column(view(on = true, n = 3, m = 2), StatusText("3 tagged", TEXT), StatusText("2 queued", MUTED), dot = true)
    @Test fun columnOffQueued() = column(view(m = 2), StatusText("2 queued", TEXT), StatusText("Waiting to upload", MUTED))
    @Test fun columnOnFailed() = column(view(on = true, n = 3, k = 2), StatusText("3 tagged", TEXT), StatusText("2 failed", DANGER), dot = true)
    @Test fun columnOffFailed() = column(view(k = 2), StatusText("2 failed", DANGER), StatusText("Open to retry", MUTED))
    @Test fun columnOnAllUploaded() = column(view(on = true, n = 3), StatusText("3 tagged", TEXT), StatusText("All uploaded", MUTED), dot = true, check = true)
    @Test fun columnOffAllUploadedCountsProjectClips() {
        val v = view().let { it.copy(snapshot = it.snapshot.copy(projectClipCount = 21)) }
        column(v, StatusText("21 clips", TEXT), StatusText("All uploaded", MUTED), check = true)
    }
    @Test fun columnOffOneClip() {
        val v = view().let { it.copy(snapshot = it.snapshot.copy(projectClipCount = 1)) }
        column(v, StatusText("1 clip", TEXT), StatusText("All uploaded", MUTED), check = true)
    }
    @Test fun projectHeadingText() = assertEquals("PROJECT", copy.projectHeading())

    @Test fun projectLabelName() = assertEquals("ep3", copy.projectLabel(view()))
    @Test fun projectLabelNone() = assertEquals("Choose project", copy.projectLabel(view(project = null)))
}
