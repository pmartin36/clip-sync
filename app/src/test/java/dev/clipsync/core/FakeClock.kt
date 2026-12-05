package dev.clipsync.core

class FakeClock(start: Long = 0L) : Clock {
    @Volatile var nowMillis: Long = start
    override fun now(): Long = nowMillis
    fun advanceBy(ms: Long) { nowMillis += ms }
}
