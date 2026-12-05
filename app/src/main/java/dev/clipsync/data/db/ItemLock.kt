package dev.clipsync.data.db

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Process-wide, non-reentrant guard over TaggedItem/Exclusion membership and upload finalization. Taken after ModeController's lock, never before it. */
object ItemLock {
    @PublishedApi internal val mutex = Mutex()

    suspend inline fun <T> withLock(block: () -> T): T = mutex.withLock(action = block)
}
