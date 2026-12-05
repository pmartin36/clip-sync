package dev.clipsync.mode

import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.SessionDao
import dev.clipsync.tagging.Reconciler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ModeResult { STARTED, NO_PROJECT, ALREADY_ON }

private val modeLock = Mutex()

class ModeController(
    private val sessionDao: SessionDao,
    private val settings: SettingsRepository,
    private val reconciler: Reconciler,
    private val clock: Clock,
) {
    suspend fun isOn(): Boolean = sessionDao.active() != null

    suspend fun start(): ModeResult = modeLock.withLock {
        val now = clock.now()
        enforceLocked(now)
        val project = settings.current().currentProject ?: return@withLock ModeResult.NO_PROJECT
        if (sessionDao.active() != null) return@withLock ModeResult.ALREADY_ON
        sessionDao.insert(Session(project = project.value, startedAt = now, endedAt = null))
        ModeResult.STARTED
    }

    suspend fun stop(): Boolean = modeLock.withLock {
        val now = clock.now()
        val enforced = enforceLocked(now)
        val s = sessionDao.active() ?: return@withLock enforced
        sessionDao.close(s.id, now)
        reconciler.reconcile()
        true
    }

    suspend fun changeProject(name: ProjectName) {
        modeLock.withLock {
            val now = clock.now()
            enforceLocked(now)
            val s = sessionDao.active()
            if (s != null && s.project != name.value) {
                sessionDao.close(s.id, now)
                sessionDao.insert(Session(project = name.value, startedAt = now, endedAt = null))
            }
            settings.setCurrentProject(name)
        }
    }

    suspend fun enforceAutoOff(now: Long): Boolean = modeLock.withLock { enforceLocked(now) }

    private suspend fun enforceLocked(now: Long): Boolean {
        val s = sessionDao.active() ?: return false
        val deadline = reconciler.autoOffDeadline(s) ?: return false
        if (deadline > now) return false
        sessionDao.close(s.id, deadline)
        reconciler.reconcile()
        return true
    }
}
