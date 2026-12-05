package dev.clipsync.tagging

import dev.clipsync.core.Clock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.ItemLock
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFs
import dev.clipsync.ssh.ConnectOutcome
import dev.clipsync.ssh.Router
import kotlinx.coroutines.CancellationException

enum class UntagResult { REMOVED, NOTHING, REMOTE_UNREACHABLE }

class Untag(
    private val sessionDao: SessionDao,
    private val taggedItemDao: TaggedItemDao,
    private val exclusionDao: ExclusionDao,
    private val settings: SettingsRepository,
    private val router: Router,
    private val projectCache: ProjectCacheDao,
    private val clock: Clock,
) {
    suspend fun untag(itemId: Long): UntagResult = remove { taggedItemDao.byId(itemId) }

    suspend fun untagLast(): UntagResult =
        remove { sessionDao.active()?.let { taggedItemDao.newestInSession(it.id) } }

    private suspend fun remove(find: suspend () -> TaggedItem?): UntagResult {
        val item = ItemLock.withLock {
            val found = find() ?: return UntagResult.NOTHING
            if (found.state != ItemState.DONE) removeLocally(found)
            found
        }
        if (item.state != ItemState.DONE) {
            if (item.state == ItemState.UPLOADING || item.bytesUploaded > 0) {
                onRemote { it.deletePart(item.project, item.displayName) }
            }
            return UntagResult.REMOVED
        }
        if (!onRemote { it.deleteFile(item.project, item.displayName) }) return UntagResult.REMOTE_UNREACHABLE
        ItemLock.withLock { removeLocally(item) }
        return UntagResult.REMOVED
    }

    private suspend fun removeLocally(item: TaggedItem) {
        exclusionDao.insert(item.mediaStoreId)
        taggedItemDao.delete(item.id)
    }

    /** Runs [op] on one Router session; false on NoRoute, HostKeyChanged or any non-cancellation exception. */
    private suspend fun onRemote(op: suspend (RemoteFs) -> Unit): Boolean = try {
        when (val outcome = router.connect()) {
            is ConnectOutcome.NoRoute, is ConnectOutcome.HostKeyChanged -> false
            is ConnectOutcome.Connected -> {
                outcome.session.use { op(RemoteFs(it, settings.current(), projectCache, clock)) }
                true
            }
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        false
    }
}
