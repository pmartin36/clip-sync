package dev.clipsync.notify

import android.app.NotificationManager
import android.content.Context
import dev.clipsync.core.Clock
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class NotificationRefresher(
    private val context: Context,
    private val status: StatusRepository,
    private val statusCopy: StatusCopy,
    private val clock: Clock,
) {
    private val throttle = NotificationThrottle(clock)
    private var runStartedAt: Long? = null
    private var job: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch { status.view.collect { render(it) } }.also { job = it }
    }

    @Synchronized
    internal fun render(view: StatusView) {
        val s = view.snapshot
        runStartedAt = if (s.syncRunState == SyncRunState.RUNNING) (runStartedAt ?: clock.now()) else null
        if (!throttle.shouldPost(s)) return
        val model = NotificationModel.from(view, statusCopy)
            ?.let { if (it.whenMillis == null) it.copy(whenMillis = runStartedAt) else it }
        val nm = context.getSystemService(NotificationManager::class.java)
        if (model == null) {
            nm.cancel(StatusNotification.NOTIFICATION_ID)
        } else {
            nm.notify(StatusNotification.NOTIFICATION_ID, StatusNotification.build(context, model))
        }
    }
}
