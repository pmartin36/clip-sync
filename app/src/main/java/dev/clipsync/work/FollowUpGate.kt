package dev.clipsync.work

object FollowUpGate {
    /** Identifies one opening of the gate; only its holder can close it. */
    class Token internal constructor()

    private val lock = Any()
    private var owner: Token? = null
    private var flag = false

    fun open(): Token = synchronized(lock) { Token().also { owner = it; flag = false } }

    fun requestWhileRunning(): Boolean = synchronized(lock) {
        if (owner != null) { flag = true; true } else false
    }

    /** Closes the gate and returns the flag, only if [token] still owns it; any other token is a no-op returning false. */
    fun closeAndConsume(token: Token): Boolean = synchronized(lock) {
        if (owner !== token) return@synchronized false
        owner = null
        flag.also { flag = false }
    }
}
