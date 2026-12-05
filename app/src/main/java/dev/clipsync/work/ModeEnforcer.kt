package dev.clipsync.work

interface ModeEnforcer { suspend fun enforce() }

object ModeEnforcerRegistry {
    @Volatile private var current: ModeEnforcer? = null
    fun set(enforcer: ModeEnforcer) { current = enforcer }
    fun get(): ModeEnforcer? = current
    fun reset() { current = null }
}
