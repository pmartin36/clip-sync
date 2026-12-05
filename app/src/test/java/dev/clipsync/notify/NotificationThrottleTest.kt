package dev.clipsync.notify

import dev.clipsync.core.FakeClock
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.SyncRunState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationThrottleTest {
    private val clock = FakeClock(10_000)
    private val throttle = NotificationThrottle(clock)

    private fun snap(tagged: Int = 1) = StatusSnapshot(
        true, BlockedReason.NONE, tagged, 0, 0, null, "p", 0, ConnectionResult.NotYet, SyncRunState.WAITING, false,
    )

    @Test fun firstCallPosts() = assertTrue(throttle.shouldPost(snap()))

    @Test fun sameSnapshotWithinSecondIsDropped() {
        throttle.shouldPost(snap())
        clock.advanceBy(500)
        assertFalse(throttle.shouldPost(snap()))
    }

    @Test fun sameSnapshotAfterSecondPosts() {
        throttle.shouldPost(snap())
        clock.advanceBy(1000)
        assertTrue(throttle.shouldPost(snap()))
    }

    @Test fun stateChangePostsAtOnce() {
        throttle.shouldPost(snap())
        clock.advanceBy(100)
        assertTrue(throttle.shouldPost(snap(tagged = 2)))
    }

    @Test fun stateChangeRestartsWindow() {
        throttle.shouldPost(snap())
        clock.advanceBy(100)
        throttle.shouldPost(snap(tagged = 2))
        clock.advanceBy(900)
        assertFalse(throttle.shouldPost(snap(tagged = 2)))
    }
}
