package dev.clipsync.status

enum class BlockedReason { NONE, NO_ROUTE, PAUSED_MOBILE_DATA, HOST_KEY_CHANGED }
enum class SyncRunState { NONE, WAITING, RUNNING }

sealed interface ConnectionResult {
    data object NotYet : ConnectionResult
    data class Connected(val route: String) : ConnectionResult
    data object Failed : ConnectionResult
}

enum class ColorToken { WARNING, DANGER, SUCCESS, ACCENT, MUTED }

data class Progress(val bytesUploaded: Long, val totalBytes: Long) {
    val percent: Int get() = if (totalBytes <= 0) 0 else (bytesUploaded * 100 / totalBytes).coerceIn(0L, 100L).toInt()
}

data class CurrentUpload(val itemId: Long, val displayName: String, val route: String)

data class StatusSnapshot(
    val modeOn: Boolean,
    val blockedReason: BlockedReason,
    val sessionTaggedCount: Int,
    val pendingCount: Int,
    val failedCount: Int,
    val currentUpload: CurrentUpload?,
    val project: String?,
    val sessionStartMillis: Long?,
    val lastConnection: ConnectionResult,
    val syncRunState: SyncRunState,
    val gaveUp: Boolean,
) {
    val offline: Boolean get() = blockedReason == BlockedReason.NO_ROUTE || lastConnection == ConnectionResult.Failed
}

data class StatusView(val snapshot: StatusSnapshot, val progress: Progress?)

enum class NotificationAction { STOP, UNTAG_LAST, CHANGE_PROJECT, UPLOAD_NOW, OPEN_SETTINGS, STOP_SYNC }

enum class WidgetAction { NONE, UNTAG_LAST, UPLOAD_NOW, OPEN_SETTINGS, SYNC }
