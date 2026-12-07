package dev.clipsync.status

import dev.clipsync.data.db.ItemState
import dev.clipsync.ui.format.Formatters

data class StatusText(val text: String, val color: ColorToken)

class StatusCopy(private val formatters: Formatters) {
    fun hostKeyChanged(): StatusText = StatusText("Host key changed", ColorToken.DANGER)

    fun statusLine(view: StatusView): StatusText {
        val s = view.snapshot
        val on = s.modeOn
        val n = s.sessionTaggedCount
        val m = s.pendingCount
        val k = s.failedCount
        val up = s.currentUpload
        val pct = view.progress?.percent ?: 0
        return when {
            s.blockedReason == BlockedReason.HOST_KEY_CHANGED ->
                StatusText("Uploads stopped · host key changed", ColorToken.DANGER)
            s.blockedReason == BlockedReason.PAUSED_MOBILE_DATA ->
                StatusText("$m clips paused · on mobile data", ColorToken.WARNING)
            on && up != null -> StatusText("$n tagged · uploading $pct% · ${up.route}", ColorToken.ACCENT)
            !on && up != null -> StatusText("$m left · $pct% · ${up.route}", ColorToken.ACCENT)
            on && s.blockedReason == BlockedReason.NO_ROUTE ->
                StatusText("$n tagged · waiting for connection", ColorToken.WARNING)
            clipsWaiting(s) ->
                StatusText("$m clips waiting · tap to sync", ColorToken.WARNING)
            !on && s.blockedReason == BlockedReason.NO_ROUTE ->
                StatusText("$m left · waiting for connection", ColorToken.WARNING)
            on && m > 0 -> StatusText("$n tagged · $m queued", ColorToken.MUTED)
            !on && m > 0 -> StatusText("$m queued", ColorToken.MUTED)
            k > 0 -> StatusText(if (on) "$n tagged · $k failed" else "$k failed", ColorToken.DANGER)
            on -> StatusText("$n tagged · all uploaded", ColorToken.MUTED)
            else -> StatusText("All clips uploaded", ColorToken.MUTED)
        }
    }

    fun widgetAction(view: StatusView): WidgetAction {
        val s = view.snapshot
        return when {
            s.blockedReason == BlockedReason.HOST_KEY_CHANGED -> WidgetAction.OPEN_SETTINGS
            s.blockedReason == BlockedReason.PAUSED_MOBILE_DATA -> WidgetAction.UPLOAD_NOW
            s.modeOn -> WidgetAction.UNTAG_LAST
            clipsWaiting(s) -> WidgetAction.SYNC
            else -> WidgetAction.NONE
        }
    }

    fun projectLabel(view: StatusView): String = view.snapshot.project ?: "Choose project"

    private fun clipsWaiting(s: StatusSnapshot): Boolean =
        !s.modeOn && s.currentUpload == null && s.pendingCount > 0 &&
            (s.gaveUp || s.syncRunState == SyncRunState.NONE)

    fun modeCard(view: StatusView): StatusText {
        val s = view.snapshot
        val start = s.sessionStartMillis
        if (s.modeOn && start != null) {
            return StatusText("Recording since ${formatters.time(start)} · ${s.sessionTaggedCount} tagged", ColorToken.MUTED)
        }
        return statusLine(view)
    }

    fun notificationVisible(view: StatusView): Boolean =
        view.snapshot.modeOn || view.snapshot.syncRunState == SyncRunState.RUNNING

    fun notificationTitle(view: StatusView): String? {
        if (!notificationVisible(view)) return null
        val s = view.snapshot
        val prefix = when {
            s.modeOn && s.blockedReason == BlockedReason.HOST_KEY_CHANGED -> "Uploads stopped"
            s.modeOn -> "YouTube mode on"
            else -> "Finishing uploads"
        }
        return if (s.project == null) prefix else "$prefix · ${s.project}"
    }

    fun notificationText(view: StatusView): String? {
        if (!notificationVisible(view)) return null
        val s = view.snapshot
        val up = s.currentUpload
        if (s.blockedReason == BlockedReason.HOST_KEY_CHANGED) return "Host key changed. Open settings to review."
        if (s.modeOn && up != null && s.blockedReason != BlockedReason.PAUSED_MOBILE_DATA) {
            val pct = view.progress?.percent ?: 0
            return "${s.sessionTaggedCount} tagged · uploading ${up.displayName} · $pct% · ${up.route}"
        }
        return statusLine(view).text
    }

    fun notificationActions(view: StatusView): List<NotificationAction> {
        if (!notificationVisible(view)) return emptyList()
        val s = view.snapshot
        return when {
            !s.modeOn -> listOf(NotificationAction.STOP_SYNC)
            s.blockedReason == BlockedReason.HOST_KEY_CHANGED ->
                listOf(NotificationAction.OPEN_SETTINGS, NotificationAction.STOP)
            s.blockedReason == BlockedReason.PAUSED_MOBILE_DATA ->
                listOf(NotificationAction.STOP, NotificationAction.UNTAG_LAST, NotificationAction.UPLOAD_NOW)
            else -> listOf(NotificationAction.STOP, NotificationAction.UNTAG_LAST, NotificationAction.CHANGE_PROJECT)
        }
    }

    fun actionLabel(action: NotificationAction): String = when (action) {
        NotificationAction.STOP -> "Stop"
        NotificationAction.UNTAG_LAST -> "Untag last"
        NotificationAction.CHANGE_PROJECT -> "Change project"
        NotificationAction.UPLOAD_NOW -> "Upload now"
        NotificationAction.OPEN_SETTINGS -> "Open settings"
        NotificationAction.STOP_SYNC -> "Stop sync"
    }

    fun pill(view: StatusView): StatusText {
        val s = view.snapshot
        return when (s.blockedReason) {
            BlockedReason.HOST_KEY_CHANGED -> hostKeyChanged()
            BlockedReason.PAUSED_MOBILE_DATA -> StatusText("Paused · mobile data", ColorToken.WARNING)
            BlockedReason.NO_ROUTE -> StatusText("Waiting for connection", ColorToken.WARNING)
            BlockedReason.NONE -> when (val c = s.lastConnection) {
                is ConnectionResult.Connected -> StatusText("Connected · ${c.route}", ColorToken.ACCENT)
                ConnectionResult.Failed -> StatusText("Not connected", ColorToken.MUTED)
                ConnectionResult.NotYet -> StatusText("Not connected yet", ColorToken.MUTED)
            }
        }
    }

    fun rowLabel(state: ItemState, progress: Progress?, route: String?, remoteOnly: Boolean): StatusText {
        if (remoteOnly) return StatusText("Only on editing machine", ColorToken.MUTED)
        return when (state) {
            ItemState.QUEUED -> StatusText("Queued", ColorToken.MUTED)
            ItemState.UPLOADING -> {
                val pct = progress?.percent ?: 0
                StatusText(if (route == null) "Uploading $pct%" else "Uploading $pct% · $route", ColorToken.ACCENT)
            }
            ItemState.DONE -> StatusText("On editing machine", ColorToken.SUCCESS)
            ItemState.FAILED -> StatusText("Failed · tap to retry", ColorToken.DANGER)
        }
    }

    fun notReachable(lastListedMillis: Long?): StatusText = StatusText(
        if (lastListedMillis == null) "Editing machine not reachable"
        else "Editing machine not reachable · last listed ${formatters.relative(lastListedMillis)}",
        ColorToken.WARNING,
    )
}
