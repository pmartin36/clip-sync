package dev.clipsync.notify

import dev.clipsync.status.BlockedReason
import dev.clipsync.status.NotificationAction
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusView

data class NotificationModel(
    val title: String,
    val text: String,
    val progress: Progress?,
    val actions: List<NotificationAction>,
    val actionLabels: List<String>,
    val whenMillis: Long?,
) {
    companion object {
        fun from(view: StatusView, statusCopy: StatusCopy): NotificationModel? {
            if (!statusCopy.notificationVisible(view)) return null
            val s = view.snapshot
            val uploading = s.currentUpload != null &&
                s.blockedReason != BlockedReason.HOST_KEY_CHANGED &&
                s.blockedReason != BlockedReason.PAUSED_MOBILE_DATA
            val actions = statusCopy.notificationActions(view)
            return NotificationModel(
                title = statusCopy.notificationTitle(view)!!,
                text = statusCopy.notificationText(view)!!,
                progress = if (uploading) view.progress ?: Progress(0, 0) else null,
                actions = actions,
                actionLabels = actions.map(statusCopy::actionLabel),
                whenMillis = if (s.modeOn) s.sessionStartMillis else null,
            )
        }
    }
}
