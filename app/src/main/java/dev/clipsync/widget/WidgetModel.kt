package dev.clipsync.widget

import dev.clipsync.status.BlockedReason
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusText
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.StatusView
import dev.clipsync.status.WidgetAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class WidgetModel(
    val modeOn: Boolean,
    val projectLabel: String,
    val hasProject: Boolean,
    val status: StatusText,
    val progressPercent: Int?,
    val action: WidgetAction,
) {
    companion object {
        suspend fun current(status: StatusRepository, copy: StatusCopy): WidgetModel = from(status.view.first(), copy)

        fun follow(views: Flow<StatusView>, copy: StatusCopy): Flow<WidgetModel> =
            views.map { from(it, copy) }.distinctUntilChanged()

        fun from(view: StatusView, copy: StatusCopy): WidgetModel {
            val s = view.snapshot
            val uploading = s.currentUpload != null &&
                s.blockedReason != BlockedReason.HOST_KEY_CHANGED &&
                s.blockedReason != BlockedReason.PAUSED_MOBILE_DATA
            val floored = view.progress?.percent?.let { it / 10 * 10 }
            val shown = view.copy(progress = floored?.let { Progress(it.toLong(), 100L) })
            return WidgetModel(
                modeOn = s.modeOn,
                projectLabel = copy.projectLabel(view),
                hasProject = s.project != null,
                status = copy.statusLine(shown),
                progressPercent = if (uploading) floored ?: 0 else null,
                action = copy.widgetAction(view),
            )
        }
    }
}
