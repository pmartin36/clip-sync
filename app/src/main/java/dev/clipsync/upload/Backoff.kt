package dev.clipsync.upload

object Backoff {
    const val BASE_SECONDS = 30L
    const val CAP_SECONDS = 300L
    fun delaySeconds(n: Int): Long = when {
        n <= 0 -> BASE_SECONDS
        n >= 4 -> CAP_SECONDS
        else -> minOf(CAP_SECONDS, BASE_SECONDS shl n)
    }
}
