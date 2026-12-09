package dev.clipsync.status

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private val BLOCKED_REASON = stringPreferencesKey("blockedReason")
private val RETRY_STREAK = intPreferencesKey("retryStreak")
private val NO_ROUTE_SINCE = longPreferencesKey("noRouteSince")
private val GAVE_UP = booleanPreferencesKey("gaveUp")

private data class SessionPart(val modeOn: Boolean, val taggedCount: Int, val startMillis: Long?, val project: String?)
private data class Persisted(val blocked: BlockedReason, val gaveUp: Boolean)
private data class Memory(val upload: CurrentUpload?, val connection: ConnectionResult)

class StatusRepository(
    private val store: DataStore<Preferences>,
    private val sessions: SessionDao,
    private val items: TaggedItemDao,
    private val settings: SettingsRepository,
    private val syncState: SyncStateSource,
) {
    private val currentUpload = MutableStateFlow<CurrentUpload?>(null)
    private val lastConnection = MutableStateFlow<ConnectionResult>(ConnectionResult.NotYet)
    private val progressState = MutableStateFlow<Progress?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val sessionPart: Flow<SessionPart> = sessions.activeFlow().flatMapLatest { s ->
        if (s == null) flowOf(SessionPart(false, 0, null, null))
        else items.countInSession(s.id).map { SessionPart(true, it, s.startedAt, s.project) }
    }

    private val persisted: Flow<Persisted> = store.data.map { prefs ->
        Persisted(
            BlockedReason.entries.firstOrNull { it.name == prefs[BLOCKED_REASON] } ?: BlockedReason.NONE,
            prefs[GAVE_UP] ?: false,
        )
    }.distinctUntilChanged()

    private val memory: Flow<Memory> = combine(currentUpload, lastConnection, ::Memory)

    @OptIn(ExperimentalCoroutinesApi::class)
    val status: Flow<StatusSnapshot> get() = base.flatMapLatest { s ->
        val project = s.project
        if (project == null) flowOf(s) else items.countDoneInProject(project).map { s.copy(projectClipCount = it) }
    }.distinctUntilChanged()

    private val base: Flow<StatusSnapshot> = combine(
        sessionPart,
        combine(items.countPending(), items.countFailedFinal(), ::Pair),
        settings.currentProject,
        syncState.state,
        combine(persisted, memory, ::Pair),
    ) { session, counts, project, run, (persist, mem) ->
        StatusSnapshot(
            modeOn = session.modeOn,
            blockedReason = persist.blocked,
            sessionTaggedCount = session.taggedCount,
            pendingCount = counts.first,
            failedCount = counts.second,
            currentUpload = mem.upload,
            project = if (session.modeOn) session.project else project?.value,
            sessionStartMillis = session.startMillis,
            lastConnection = mem.connection,
            syncRunState = run,
            gaveUp = persist.gaveUp,
        )
    }.distinctUntilChanged()

    val progress: Flow<Progress?> get() = progressState

    val view: Flow<StatusView> = combine(status, progressState, ::StatusView)

    suspend fun setBlocked(reason: BlockedReason) {
        store.edit { it[BLOCKED_REASON] = reason.name }
    }

    fun setUploading(upload: CurrentUpload) {
        progressState.value = null
        currentUpload.value = upload
    }

    fun setProgress(bytesUploaded: Long, totalBytes: Long) {
        progressState.value = Progress(bytesUploaded, totalBytes)
    }

    fun clearUploading() {
        progressState.value = null
        currentUpload.value = null
    }

    fun setConnection(result: ConnectionResult) {
        lastConnection.value = result
    }

    suspend fun retryStreak(): Int = store.data.first()[RETRY_STREAK] ?: 0

    suspend fun setRetryStreak(n: Int) {
        store.edit { it[RETRY_STREAK] = n }
    }

    suspend fun noRouteSince(): Long? = store.data.first()[NO_ROUTE_SINCE]

    suspend fun markNoRouteSince(now: Long) {
        store.edit { if (NO_ROUTE_SINCE !in it) it[NO_ROUTE_SINCE] = now }
    }

    suspend fun markGaveUp() {
        store.edit { it[GAVE_UP] = true }
    }

    suspend fun resetGiveUp() {
        store.edit {
            it.remove(GAVE_UP)
            it.remove(NO_ROUTE_SINCE)
        }
    }
}
