package dev.clipsync.widget

import dev.clipsync.core.FakeClock
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ColorToken
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusColumn
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.StatusText
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import dev.clipsync.status.WidgetAction
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetModelTest {
    private val copy = StatusCopy(Formatters(FakeClock(0L), ZoneOffset.UTC))
    private val up = CurrentUpload(1, "VID_1.mp4", "LAN")

    private fun view(
        on: Boolean = false, blocked: BlockedReason = BlockedReason.NONE, n: Int = 0, m: Int = 0, k: Int = 0,
        upload: CurrentUpload? = null, pct: Int? = null, project: String? = "ep3",
        run: SyncRunState = SyncRunState.WAITING, gaveUp: Boolean = false,
    ) = StatusView(
        StatusSnapshot(on, blocked, n, m, k, upload, project, null, ConnectionResult.NotYet, run, gaveUp),
        pct?.let { Progress(it.toLong(), 100L) },
    )

    private fun model(v: StatusView) = WidgetModel.from(v, copy)

    private fun check(v: StatusView, on: Boolean, column: StatusColumn, action: WidgetAction, label: String = "ep3") {
        val m = model(v)
        assertEquals(on, m.modeOn)
        assertEquals(label, m.projectLabel)
        assertEquals("PROJECT", m.projectHeading)
        assertEquals(column, m.column)
        assertEquals(column.progressPercent, m.progressPercent)
        assertEquals(action, m.action)
    }

    private fun t(text: String, color: ColorToken) = StatusText(text, color)

    @Test fun state1OffIdle() = check(view(), false,
        StatusColumn(t("0 clips", ColorToken.TEXT), t("All uploaded", ColorToken.MUTED), null, false, true), WidgetAction.NONE)
    @Test fun state2OnUploading() = check(view(on = true, n = 3, m = 2, upload = up, pct = 42), true,
        StatusColumn(t("3 tagged", ColorToken.TEXT), null, 40, true, false), WidgetAction.NONE)
    @Test fun state3OnNoRoute() = check(view(on = true, blocked = BlockedReason.NO_ROUTE, n = 3, m = 2), true,
        StatusColumn(t("3 tagged", ColorToken.TEXT), t("No connection", ColorToken.WARNING), null, true, false), WidgetAction.NONE)
    @Test fun state4OffUploading() = check(view(m = 2, upload = up, pct = 24), false,
        StatusColumn(t("2 queued", ColorToken.TEXT), null, 20, false, false), WidgetAction.NONE)
    @Test fun state5Paused() = check(view(blocked = BlockedReason.PAUSED_MOBILE_DATA, m = 3), false,
        StatusColumn(t("3 paused", ColorToken.WARNING), t("Tap to upload", ColorToken.MUTED), null, false, false), WidgetAction.UPLOAD_NOW)
    @Test fun state6HostKey() = check(view(blocked = BlockedReason.HOST_KEY_CHANGED, m = 3), false,
        StatusColumn(t("Stopped", ColorToken.DANGER), t("Host key changed", ColorToken.MUTED), null, false, false), WidgetAction.OPEN_SETTINGS)
    @Test fun state7TapToSync() = check(view(m = 5, run = SyncRunState.NONE), false,
        StatusColumn(t("5 waiting", ColorToken.WARNING), t("Tap to sync", ColorToken.MUTED), null, false, false), WidgetAction.SYNC)

    private fun uploading(pct: Int?) = view(on = true, n = 1, upload = up, pct = pct)

    @Test fun sixtyFloorsToSixty() = assertEquals(60, model(uploading(60)).progressPercent)
    @Test fun sixtyFiveFloorsToSixty() = assertEquals(60, model(uploading(65)).progressPercent)
    @Test fun sixtyNineFloorsToSixty() = assertEquals(60, model(uploading(69)).progressPercent)
    @Test fun seventyStaysSeventy() = assertEquals(70, model(uploading(70)).progressPercent)
    @Test fun hundredStaysHundred() = assertEquals(100, model(uploading(100)).progressPercent)
    @Test fun uploadWithoutProgressIsZero() = assertEquals(0, model(uploading(null)).progressPercent)
    @Test fun noUploadGivesNoProgressEvenWithStaleProgress() = assertNull(model(view(on = true, n = 1, pct = 50)).progressPercent)
    @Test fun pausedWithUploadGivesNoProgress() =
        assertNull(model(view(blocked = BlockedReason.PAUSED_MOBILE_DATA, m = 1, upload = up, pct = 50)).progressPercent)
    @Test fun hostKeyWithUploadGivesNoProgress() =
        assertNull(model(view(blocked = BlockedReason.HOST_KEY_CHANGED, m = 1, upload = up, pct = 50)).progressPercent)
    @Test fun sameStepGivesEqualModels() = assertEquals(model(uploading(61)), model(uploading(68)))

    @Test fun noProjectLabel() {
        val m = model(view(project = null))
        assertEquals("Choose project", m.projectLabel)
        assertEquals(false, m.hasProject)
    }
    @Test fun projectLabelName() {
        val m = model(view())
        assertEquals("ep3", m.projectLabel)
        assertEquals(true, m.hasProject)
    }
}
