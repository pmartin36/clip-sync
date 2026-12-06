package dev.clipsync.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class WidgetRefresher(
    private val views: Flow<StatusView>,
    private val statusCopy: StatusCopy,
    private val update: suspend () -> Unit,
) {
    private var job: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            views.map { WidgetModel.from(it, statusCopy) }
                .distinctUntilChanged()
                .conflate()
                .collect { push() }
        }.also { job = it }
    }

    private suspend fun push() {
        try {
            update()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ClipSyncWidget", "widget update threw", e)
        }
    }

    companion object {
        fun glance(context: Context, views: Flow<StatusView>, statusCopy: StatusCopy): WidgetRefresher =
            WidgetRefresher(views, statusCopy) { ClipWidget().updateAll(context) }
    }
}
