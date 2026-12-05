package dev.clipsync.notify

import dev.clipsync.core.Clock
import dev.clipsync.status.StatusSnapshot

class NotificationThrottle(private val clock: Clock) {
    private var last: StatusSnapshot? = null
    private var lastPostAt = 0L

    @Synchronized
    fun shouldPost(state: StatusSnapshot): Boolean {
        val now = clock.now()
        val post = last == null || state != last || now - lastPostAt >= MIN_INTERVAL_MILLIS
        if (post) {
            last = state
            lastPostAt = now
        }
        return post
    }

    private companion object {
        const val MIN_INTERVAL_MILLIS = 1000L
    }
}
