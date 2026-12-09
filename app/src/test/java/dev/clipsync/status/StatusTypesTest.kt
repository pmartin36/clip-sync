package dev.clipsync.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StatusTypesTest {
    private fun snap(reason: BlockedReason, conn: ConnectionResult) = StatusSnapshot(
        modeOn = false, blockedReason = reason, sessionTaggedCount = 0, pendingCount = 0, failedCount = 0,
        currentUpload = null, project = null, sessionStartMillis = null, lastConnection = conn,
        syncRunState = SyncRunState.NONE, gaveUp = false,
    )

    @Test fun percentHalf() = assertEquals(50, Progress(500, 1000).percent)
    @Test fun percentZeroTotalIsZero() = assertEquals(0, Progress(0, 0).percent)
    @Test fun percentFloors() = assertEquals(99, Progress(999, 1000).percent)
    @Test fun percentCompleteIs100() = assertEquals(100, Progress(1000, 1000).percent)

    @Test fun offlineTruthTable() {
        for (reason in BlockedReason.entries) {
            for (conn in listOf(ConnectionResult.NotYet, ConnectionResult.Connected("home"), ConnectionResult.Failed)) {
                val expected = reason == BlockedReason.NO_ROUTE || conn == ConnectionResult.Failed
                assertEquals("$reason/$conn", expected, snap(reason, conn).offline)
            }
        }
    }

    @Test fun connectedHasValueEqualityAndRoute() {
        assertEquals(ConnectionResult.Connected("lan"), ConnectionResult.Connected("lan"))
        assertEquals("lan", ConnectionResult.Connected("lan").route)
        assertSame(ConnectionResult.NotYet, ConnectionResult.NotYet)
    }

    @Test fun statusViewHoldsSnapshotAndNullableProgress() {
        val s = snap(BlockedReason.NONE, ConnectionResult.NotYet)
        assertNull(StatusView(s, null).progress)
        assertEquals(Progress(1, 2), StatusView(s, Progress(1, 2)).progress)
        assertSame(s, StatusView(s, null).snapshot)
    }

    @Test fun enumConstantsInOrder() {
        assertEquals(listOf("NONE", "NO_ROUTE", "PAUSED_MOBILE_DATA", "HOST_KEY_CHANGED"), BlockedReason.entries.map { it.name })
        assertEquals(listOf("NONE", "WAITING", "RUNNING"), SyncRunState.entries.map { it.name })
        assertEquals(listOf("WARNING", "DANGER", "SUCCESS", "ACCENT", "MUTED", "TEXT"), ColorToken.entries.map { it.name })
        assertEquals(
            listOf("STOP", "UNTAG_LAST", "CHANGE_PROJECT", "UPLOAD_NOW", "OPEN_SETTINGS", "STOP_SYNC"),
            NotificationAction.entries.map { it.name },
        )
        assertEquals(listOf("NONE", "UPLOAD_NOW", "OPEN_SETTINGS", "SYNC"), WidgetAction.entries.map { it.name })
    }
}
