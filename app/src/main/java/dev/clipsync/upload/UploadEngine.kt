package dev.clipsync.upload

import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ItemLock
import dev.clipsync.data.db.MAX_ATTEMPTS
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFs
import dev.clipsync.sftp.RemotePaths
import dev.clipsync.ssh.ConnectOutcome
import dev.clipsync.ssh.RemoteSession
import dev.clipsync.ssh.Router
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.StatusRepository
import java.io.FileNotFoundException
import java.io.IOException
import java.util.EnumSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.schmizz.sshj.sftp.OpenMode

enum class RunResult { DONE_ALL, NO_ROUTE, NO_NETWORK, HOST_KEY_CHANGED, PAUSED, FAILED_ATTEMPT, INTERRUPTED }

class UploadEngine(
    private val items: TaggedItemDao,
    private val projectCache: ProjectCacheDao,
    private val settings: SettingsRepository,
    private val status: StatusRepository,
    private val router: Router,
    private val source: SourceReader,
    private val logger: UploadLogger,
    private val clock: Clock,
    private val delayMillis: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val chunkBytes: Int = DEFAULT_CHUNK_BYTES,
) {
    init { require(chunkBytes in 1..MAX_CHUNK_BYTES) }

    suspend fun evaluateEligibility(network: NetworkState): Eligibility {
        val decision = UploadPolicy.decide(settings.current(), network)
        if (!items.hasPending()) return decision
        val current = status.status.first().blockedReason
        if (current == BlockedReason.HOST_KEY_CHANGED) return decision
        when (decision) {
            Eligibility.PAUSED_MOBILE_DATA -> status.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
            Eligibility.NO_NETWORK -> status.setBlocked(BlockedReason.NO_ROUTE)
            Eligibility.ALLOWED -> if (current == BlockedReason.PAUSED_MOBILE_DATA) status.setBlocked(BlockedReason.NONE)
        }
        return decision
    }

    suspend fun run(network: NetworkState, isStopped: () -> Boolean): RunResult {
        items.resetUploadingToQueued()
        when (evaluateEligibility(network)) {
            Eligibility.PAUSED_MOBILE_DATA -> return finish(RunResult.PAUSED)
            Eligibility.NO_NETWORK -> return finish(RunResult.NO_NETWORK)
            Eligibility.ALLOWED -> Unit
        }
        val s = settings.current()
        return when (val outcome = router.connect()) {
            ConnectOutcome.NoRoute -> {
                status.setBlocked(BlockedReason.NO_ROUTE)
                status.markNoRouteSince(clock.now())
                status.setConnection(ConnectionResult.Failed)
                finish(RunResult.NO_ROUTE)
            }
            ConnectOutcome.HostKeyChanged -> {
                status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
                status.setConnection(ConnectionResult.Failed)
                finish(RunResult.HOST_KEY_CHANGED)
            }
            is ConnectOutcome.Connected -> {
                status.setBlocked(BlockedReason.NONE)
                status.setRetryStreak(0)
                status.resetGiveUp()
                status.setConnection(ConnectionResult.Connected(outcome.session.route))
                finish(outcome.session.use { session ->
                    process(session, RemoteFs(session, s, projectCache, clock), s.projectsFolder, isStopped)
                })
            }
        }
    }

    private suspend fun finish(result: RunResult): RunResult {
        if (!items.hasPending()) settings.setUploadNowActive(false)
        return result
    }

    private enum class Outcome { DONE, GONE, DELETED, INTERRUPTED, FAILED }

    private class SourceDeleted(cause: FileNotFoundException) : Exception(cause)

    private inline fun <T> fromSource(read: () -> T): T =
        try { read() } catch (e: FileNotFoundException) { throw SourceDeleted(e) }

    private fun endOf(failed: Boolean): RunResult = if (failed) RunResult.FAILED_ATTEMPT else RunResult.DONE_ALL

    private suspend fun process(session: RemoteSession, fs: RemoteFs, folder: String, isStopped: () -> Boolean): RunResult {
        var waitStart: Long? = null
        val tried = HashSet<Long>()
        var failed = false
        while (true) {
            val queued = items.queuedOldestFirst().filter { it.id !in tried }
            if (queued.isEmpty()) return endOf(failed)
            var progressed = false
            for (tagged in queued) {
                val item = try {
                    if (fromSource { source.isPending(tagged.contentUri) }) continue
                    if (tagged.sourcePending) finishSource(tagged) else tagged
                } catch (e: SourceDeleted) {
                    if (tagged.sourcePending) dropUnfinished(fs, tagged) else failDeleted(fs, tagged)
                    progressed = true
                    continue
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failAttempt(tagged, e)
                    tried.add(tagged.id)
                    failed = true
                    progressed = true
                    continue
                }
                when (uploadOne(session, fs, folder, item, isStopped)) {
                    Outcome.DONE, Outcome.GONE, Outcome.DELETED -> progressed = true
                    Outcome.INTERRUPTED -> return RunResult.INTERRUPTED
                    Outcome.FAILED -> {
                        tried.add(item.id)
                        failed = true
                        progressed = true
                    }
                }
            }
            if (progressed) {
                waitStart = null
                continue
            }
            val start = waitStart ?: clock.now().also { waitStart = it }
            if (isStopped()) return RunResult.INTERRUPTED
            if (clock.now() - start >= PENDING_WAIT_MS) return endOf(failed)
            delayMillis(PENDING_RECHECK_MS)
            if (isStopped()) return RunResult.INTERRUPTED
        }
    }

    /** Takes the final name and duration of a row that was still being written when it was tagged. */
    private suspend fun finishSource(item: TaggedItem): TaggedItem {
        val d = withContext(Dispatchers.IO) { fromSource { source.details(item.contentUri) } }
        val finished = item.copy(
            displayName = d.displayName ?: item.displayName,
            durationMs = d.durationMs ?: item.durationMs,
            sourcePending = false,
        )
        items.markSourceFinished(item.id, finished.displayName, finished.durationMs)
        return finished
    }

    /** A row deleted before it ever finished never held a clip (an abandoned camera file): remove it rather than fail it. */
    private suspend fun dropUnfinished(fs: RemoteFs, item: TaggedItem) {
        ItemLock.withLock { items.delete(item.id) }
        if (ProjectName.parse(item.project) == null) return
        try {
            fs.deletePart(item.project, item.displayName)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }

    private suspend fun failDeleted(fs: RemoteFs, item: TaggedItem) {
        items.markFailedAttempt(item.id, MAX_ATTEMPTS, SOURCE_DELETED)
        if (ProjectName.parse(item.project) == null) return
        try {
            fs.deletePart(item.project, item.displayName)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }

    private suspend fun failAttempt(item: TaggedItem, e: Exception) {
        items.markFailedAttempt(item.id, item.attempts + 1, "transfer failed: ${e.message ?: e.javaClass.simpleName}")
    }

    private suspend fun uploadOne(
        session: RemoteSession,
        fs: RemoteFs,
        folder: String,
        item: TaggedItem,
        isStopped: () -> Boolean,
    ): Outcome {
        try {
            items.updateState(item.id, ItemState.UPLOADING)
            status.setUploading(CurrentUpload(item.id, item.displayName, session.route))
            val name = ProjectName.parse(item.project)
            if (name == null) {
                items.markFailedAttempt(item.id, item.attempts + 1, INVALID_PROJECT)
                return Outcome.FAILED
            }
            return try {
                transfer(session, fs, folder, item, name, isStopped)
            } catch (e: SourceDeleted) {
                failDeleted(fs, item)
                Outcome.DELETED
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failAttempt(item, e)
                Outcome.FAILED
            }
        } finally {
            status.clearUploading()
        }
    }

    private suspend fun transfer(
        session: RemoteSession,
        fs: RemoteFs,
        folder: String,
        item: TaggedItem,
        name: ProjectName,
        isStopped: () -> Boolean,
    ): Outcome {
        val id = item.id
        val home = session.home
        fs.ensureProjectDir(name)
        val total = withContext(Dispatchers.IO) { fromSource { source.size(item.contentUri) } }
        items.updateSize(id, total)
        if (fs.stat(item.project, item.displayName)?.size == total) {
            items.updateProgress(id, total)
            items.markDone(id, clock.now(), session.route)
            return Outcome.DONE
        }
        val partPath = RemotePaths.part(home, folder, item.project, item.displayName)
        var offset = withContext(Dispatchers.IO) { session.sftp.statExistence(partPath)?.size ?: 0L }
        if (offset > total) {
            fs.deletePart(item.project, item.displayName)
            offset = 0
        }
        logger.start(id, total, offset)
        val started = clock.now()
        items.updateProgress(id, offset)

        val interim = copyChunks(session, partPath, item, total, offset, isStopped)
        if (interim == Outcome.GONE) {
            fs.deletePart(item.project, item.displayName)
            return Outcome.GONE
        }
        if (interim == Outcome.INTERRUPTED) return Outcome.INTERRUPTED

        ItemLock.withLock {
            if (items.byId(id) == null) {
                fs.deletePart(item.project, item.displayName)
                return Outcome.GONE
            }
            val written = withContext(Dispatchers.IO) { session.sftp.statExistence(partPath)?.size }
            if (written != total) throw IOException("size mismatch")
            fs.deleteFile(item.project, item.displayName)
            withContext(Dispatchers.IO) {
                session.sftp.rename(partPath, RemotePaths.file(home, folder, item.project, item.displayName))
            }
            items.markDone(id, clock.now(), session.route)
        }
        logger.done(id, total, clock.now() - started)
        return Outcome.DONE
    }

    /** Streams source bytes into the `.part` from [start]; returns DONE when complete, GONE or INTERRUPTED when stopped between chunks. */
    private suspend fun copyChunks(
        session: RemoteSession,
        partPath: String,
        item: TaggedItem,
        total: Long,
        start: Long,
        isStopped: () -> Boolean,
    ): Outcome {
        var offset = start
        val buf = ByteArray(chunkBytes)
        val input = withContext(Dispatchers.IO) { fromSource { source.open(item.contentUri, offset) } }
        input.use {
            val remote = withContext(Dispatchers.IO) { session.sftp.open(partPath, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT)) }
            remote.use {
                val out = remote.RemoteFileOutputStream(start, MAX_IN_FLIGHT_WRITES - 1)
                while (offset < total) {
                    val len = minOf(chunkBytes.toLong(), total - offset).toInt()
                    val base = offset
                    withContext(Dispatchers.IO) {
                        var filled = 0
                        while (filled < len) {
                            val n = input.read(buf, filled, len - filled)
                            if (n < 0) throw IOException("source ended at ${base + filled}")
                            filled += n
                        }
                        var k = 0
                        while (k < len) {
                            val part = minOf(SFTP_WRITE_BYTES, len - k)
                            out.write(buf, k, part)
                            k += part
                        }
                        out.flush()
                    }
                    offset += len
                    items.updateProgress(item.id, offset)
                    status.setProgress(offset, total)
                    if (offset < total) {
                        if (items.byId(item.id) == null) return Outcome.GONE
                        if (isStopped()) return Outcome.INTERRUPTED
                    }
                }
            }
        }
        return Outcome.DONE
    }

    companion object {
        const val DEFAULT_CHUNK_BYTES = 1 shl 20
        const val MAX_CHUNK_BYTES = 4 shl 20
        const val SFTP_WRITE_BYTES = 32 * 1024
        const val MAX_IN_FLIGHT_WRITES = 32
        const val PENDING_RECHECK_MS = 5_000L
        const val PENDING_WAIT_MS = 120_000L
        const val INVALID_PROJECT = "invalid project name"
        const val SOURCE_DELETED = "source deleted from phone"
    }
}
