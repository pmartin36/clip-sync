package dev.clipsync.work

import dev.clipsync.upload.NetworkState
import dev.clipsync.upload.RunResult
import kotlinx.coroutines.sync.Mutex

fun interface EngineRun { suspend fun run(network: NetworkState, isStopped: () -> Boolean): RunResult }

class EngineRunner(private val run: EngineRun) {
    val busy: Boolean get() = LOCK.isLocked

    suspend fun run(network: NetworkState, isStopped: () -> Boolean): RunResult? {
        if (!LOCK.tryLock()) return null
        try {
            return run.run(network, isStopped)
        } finally {
            LOCK.unlock()
        }
    }

    private companion object {
        val LOCK = Mutex()
    }
}
