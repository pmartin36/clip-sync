package dev.clipsync.work

import dev.clipsync.upload.Backoff
import dev.clipsync.upload.RunResult

data class Decision(val action: Action, val delaySeconds: Long = 0, val incrementStreak: Boolean = false) {
    enum class Action { NONE, FOLLOW_UP, GIVE_UP, RETRY }
}

object WorkDecision {
    const val GIVE_UP_AFTER_MS = 10 * 60 * 1000L

    fun after(
        result: RunResult,
        modeOn: Boolean,
        now: Long,
        noRouteSince: Long?,
        lastSessionEndedAt: Long?,
        retryStreak: Int,
        maxQueuedAttempts: Int,
    ): Decision = when (result) {
        RunResult.DONE_ALL, RunResult.HOST_KEY_CHANGED -> Decision(Decision.Action.NONE)
        RunResult.NO_ROUTE -> {
            val since = noRouteSince?.let { maxOf(it, lastSessionEndedAt ?: 0L) }
            if (!modeOn && since != null && now >= since + GIVE_UP_AFTER_MS) {
                Decision(Decision.Action.GIVE_UP)
            } else {
                Decision(Decision.Action.FOLLOW_UP, Backoff.delaySeconds(retryStreak), incrementStreak = true)
            }
        }
        RunResult.FAILED_ATTEMPT ->
            Decision(Decision.Action.FOLLOW_UP, Backoff.delaySeconds(maxQueuedAttempts - 1))
        RunResult.NO_NETWORK, RunResult.PAUSED -> Decision(Decision.Action.FOLLOW_UP, 0)
        RunResult.INTERRUPTED -> Decision(Decision.Action.RETRY)
    }
}
