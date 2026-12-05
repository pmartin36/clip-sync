package dev.clipsync.mode

import dev.clipsync.data.AutoOffDelay

object AutoOff {
    /** max(sessionStart, lastTagMillis ?: sessionStart) + delay.millis; null when delay is NEVER. */
    fun deadline(sessionStart: Long, lastTagMillis: Long?, delay: AutoOffDelay): Long? {
        val millis = delay.millis ?: return null
        return maxOf(sessionStart, lastTagMillis ?: sessionStart) + millis
    }
}
