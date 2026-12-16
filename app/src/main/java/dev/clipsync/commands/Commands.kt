package dev.clipsync.commands

import dev.clipsync.core.Clock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.mode.ModeController
import dev.clipsync.mode.ModeResult
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.Untag
import dev.clipsync.tagging.UntagResult
import dev.clipsync.work.ModeEnforcer
import dev.clipsync.work.ModeScheduler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Commands(
    private val modeController: ModeController,
    private val modeScheduler: ModeScheduler,
    private val uploadScheduler: UploadScheduler,
    private val untag: Untag,
    private val settings: SettingsRepository,
    private val status: StatusRepository,
    private val reconcileDeadline: suspend () -> Long?,
    private val sessionDao: SessionDao,
    private val taggedItemDao: TaggedItemDao,
    private val clock: Clock,
) : ModeEnforcer {
    suspend fun startMode(): ModeResult = commandsLock.withLock {
        enforceLocked(true)
        val res = modeController.start()
        if (res == ModeResult.STARTED) {
            status.resetGiveUp()
            modeScheduler.onModeStarted(settings.current().tagPhotos, reconcileDeadline())
        }
        res
    }

    suspend fun stopMode() = commandsLock.withLock {
        enforceLocked(true)
        if (modeController.stop()) stoppedLocked(true)
    }

    suspend fun untag(itemId: Long): UntagResult = commandsLock.withLock { untag.untag(itemId) }

    suspend fun markPhoneDeleted(itemIds: List<Long>) = commandsLock.withLock { taggedItemDao.markPhoneDeleted(itemIds) }

    suspend fun retry(itemId: Long) = commandsLock.withLock {
        taggedItemDao.resetAttempts(itemId)
        uploadScheduler.syncNow()
    }

    suspend fun syncNow() = commandsLock.withLock { uploadScheduler.syncNow() }

    suspend fun stopSync() = commandsLock.withLock { uploadScheduler.stopSync() }

    suspend fun uploadNow() = commandsLock.withLock {
        settings.setUploadNowActive(true)
        uploadScheduler.requiredNetworkChanged()
    }

    suspend fun setAllowMobileData(on: Boolean) = commandsLock.withLock {
        settings.setAllowMobileData(on)
        uploadScheduler.requiredNetworkChanged()
    }

    suspend fun changeProject(name: ProjectName) = commandsLock.withLock {
        enforceLocked(true)
        modeController.changeProject(name)
        if (modeOn()) modeScheduler.onDeadlineChanged(reconcileDeadline())
    }

    suspend fun setTagPhotos(on: Boolean) = commandsLock.withLock {
        settings.setTagPhotos(on)
        if (modeOn()) modeScheduler.onTriggerUrisChanged(on)
    }

    suspend fun setAutoOffDelay(delay: AutoOffDelay) = commandsLock.withLock {
        settings.setAutoOffDelay(delay)
        if (modeOn()) modeScheduler.onDeadlineChanged(reconcileDeadline())
    }

    override suspend fun enforce() = commandsLock.withLock { enforceLocked(true) }

    suspend fun onAppStart() = commandsLock.withLock {
        enforceLocked(false)
        modeScheduler.ensureModeJobs(modeOn(), settings.current().tagPhotos, reconcileDeadline())
    }

    private suspend fun enforceLocked(requestUpload: Boolean) {
        if (modeController.enforceAutoOff(clock.now())) {
            stoppedLocked(requestUpload)
        } else if (modeOn()) {
            modeScheduler.onDeadlineChanged(reconcileDeadline())
        }
    }

    private suspend fun stoppedLocked(requestUpload: Boolean) {
        modeScheduler.onModeStopped()
        if (requestUpload && taggedItemDao.hasPending()) uploadScheduler.requestUpload()
    }

    private suspend fun modeOn(): Boolean = sessionDao.active() != null
}

private val commandsLock = Mutex()
