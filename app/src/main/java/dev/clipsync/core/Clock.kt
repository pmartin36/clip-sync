package dev.clipsync.core

interface Clock { fun now(): Long }

object RealClock : Clock {
    override fun now(): Long = System.currentTimeMillis()
}
