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
            clipsWaiting(s) -> WidgetAction.SYNC
            else -> WidgetAction.NONE
        }
    }

    fun statusColumn(view: StatusView): StatusColumn {
        val s = view.snapshot
        val on = s.modeOn
        val tagged = StatusText("${s.sessionTaggedCount} tagged", ColorToken.TEXT)
        val queued = StatusText("${s.pendingCount} queued", ColorToken.TEXT)
        fun col(main: StatusText, sub: StatusText?, dot: Boolean = false, check: Boolean = false, pct: Int? = null) =
            StatusColumn(main, sub, pct, dot, check)
        val noConnection = StatusText("No connection", ColorToken.WARNING)
        return when {
            s.blockedReason == BlockedReason.HOST_KEY_CHANGED ->
                col(StatusText("Stopped", ColorToken.DANGER), StatusText("Host key changed", ColorToken.MUTED))
            s.blockedReason == BlockedReason.PAUSED_MOBILE_DATA ->
                col(StatusText("${s.pendingCount} paused", ColorToken.WARNING), StatusText("Tap to upload", ColorToken.MUTED))
            s.currentUpload != null -> col(if (on) tagged else queued, null, dot = on, pct = view.progress?.percent ?: 0)
            on && s.blockedReason == BlockedReason.NO_ROUTE -> col(tagged, noConnection, dot = true)
            clipsWaiting(s) ->
                col(StatusText("${s.pendingCount} waiting", ColorToken.WARNING), StatusText("Tap to sync", ColorToken.MUTED))
            !on && s.blockedReason == BlockedReason.NO_ROUTE -> col(queued, noConnection)
            on && s.pendingCount > 0 -> col(tagged, StatusText("${s.pendingCount} queued", ColorToken.MUTED), dot = true)
            !on && s.pendingCount > 0 -> col(queued, StatusText("Waiting to upload", ColorToken.MUTED))
            on && s.failedCount > 0 -> col(tagged, StatusText("${s.failedCount} failed", ColorToken.DANGER), dot = true)
            s.failedCount > 0 ->
                col(StatusText("${s.failedCount} failed", ColorToken.DANGER), StatusText("Open to retry", ColorToken.MUTED))
            on -> col(tagged, StatusText("All uploaded", ColorToken.MUTED), dot = true, check = true)
            else -> col(StatusText(formatters.clipCount(s.projectClipCount), ColorToken.TEXT),
                StatusText("All uploaded", ColorToken.MUTED), check = true)
        }
    }

    fun projectHeading(): String = "PROJECT"

    fun projectLabel(view: StatusView): String = view.snapshot.project ?: "Choose project"

    private fun clipsWaiting(s: StatusSnapshot): Boolean =
        !s.modeOn && s.currentUpload == null && s.pendingCount > 0 &&
            (s.gaveUp || s.syncRunState == SyncRunState.NONE)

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
