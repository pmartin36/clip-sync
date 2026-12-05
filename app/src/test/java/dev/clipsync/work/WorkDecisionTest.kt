package dev.clipsync.work

import dev.clipsync.upload.RunResult
import dev.clipsync.work.Decision.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkDecisionTest {
    private val min = 60_000L

    private fun d(
        r: RunResult, modeOn: Boolean = true, now: Long = 0, since: Long? = null, ended: Long? = null,
        streak: Int = 0, attempts: Int = 1,
    ) = WorkDecision.after(r, modeOn, now, since, ended, streak, attempts)

    @Test fun doneAllIsNoneInBothModes() {
        for (m in listOf(true, false)) assertEquals(Decision(Action.NONE), d(RunResult.DONE_ALL, m))
    }

    @Test fun hostKeyChangedIsNoneInBothModes() {
        for (m in listOf(true, false)) assertEquals(Decision(Action.NONE), d(RunResult.HOST_KEY_CHANGED, m))
    }

    @Test fun interruptedIsRetryInBothModes() {
        for (m in listOf(true, false)) assertEquals(Decision(Action.RETRY), d(RunResult.INTERRUPTED, m))
    }

    @Test fun noNetworkAndPausedFollowUpWithZeroDelayAndNoIncrement() {
        for (r in listOf(RunResult.NO_NETWORK, RunResult.PAUSED)) for (m in listOf(true, false)) {
            assertEquals(Decision(Action.FOLLOW_UP, 0, false), d(r, m, streak = 3))
        }
    }

    @Test fun noRouteModeOnFollowsStreakBackoff() {
        val expected = listOf(30L, 60, 120, 240, 300, 300)
        expected.forEachIndexed { s, e ->
            assertEquals(Decision(Action.FOLLOW_UP, e, true), d(RunResult.NO_ROUTE, true, streak = s))
        }
    }

    @Test fun noRouteModeOnNeverGivesUp() {
        assertEquals(Action.FOLLOW_UP, d(RunResult.NO_ROUTE, true, now = 20 * min, since = 0).action)
    }

    @Test fun noRouteModeOffJustBeforeWindowFollowsUp() {
        assertEquals(Decision(Action.FOLLOW_UP, 30, true), d(RunResult.NO_ROUTE, false, now = 10 * min - 1000, since = 0))
    }

    @Test fun noRouteModeOffAtWindowGivesUp() {
        assertEquals(Decision(Action.GIVE_UP), d(RunResult.NO_ROUTE, false, now = 10 * min, since = 0))
    }

    @Test fun noRouteModeOffMeasuresFromLaterSessionEnd() {
        val ended = 100 * min
        assertEquals(Action.FOLLOW_UP, d(RunResult.NO_ROUTE, false, now = ended + 10 * min - 1000, since = 0, ended = ended).action)
        assertEquals(Action.GIVE_UP, d(RunResult.NO_ROUTE, false, now = ended + 10 * min, since = 0, ended = ended).action)
    }

    @Test fun noRouteModeOffMeasuresFromNoRouteSinceWhenSessionEndedEarlier() {
        val since = 100 * min
        assertEquals(Action.FOLLOW_UP, d(RunResult.NO_ROUTE, false, now = since + 10 * min - 1000, since = since, ended = 5 * min).action)
        assertEquals(Action.GIVE_UP, d(RunResult.NO_ROUTE, false, now = since + 10 * min, since = since, ended = 5 * min).action)
    }

    @Test fun noRouteModeOffNullSinceNeverGivesUp() {
        assertEquals(Action.FOLLOW_UP, d(RunResult.NO_ROUTE, false, now = 50 * min, since = null).action)
    }

    @Test fun noRouteModeOffFollowUpDelayFollowsStreak() {
        assertEquals(Decision(Action.FOLLOW_UP, 240, true), d(RunResult.NO_ROUTE, false, now = min, since = 0, streak = 3))
    }

    @Test fun failedAttemptDelayFollowsAttemptsWithoutIncrement() {
        listOf(1 to 30L, 2 to 60L, 3 to 120L).forEach { (a, e) ->
            for (m in listOf(true, false)) assertEquals(Decision(Action.FOLLOW_UP, e, false), d(RunResult.FAILED_ATTEMPT, m, attempts = a))
        }
    }

    @Test fun failedAttemptNeverGivesUpWithOldNoRouteSince() {
        assertEquals(Decision(Action.FOLLOW_UP, 30, false), d(RunResult.FAILED_ATTEMPT, false, now = 20 * min, since = 0))
    }
}
