package dev.clipsync.widget

import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusColumn
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.StatusView
import dev.clipsync.status.WidgetAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class WidgetModel(
    val modeOn: Boolean,
    val projectHeading: String,
    val projectLabel: String,
    val hasProject: Boolean,
    val column: StatusColumn,
    val action: WidgetAction,
) {
    val progressPercent: Int? get() = column.progressPercent

    companion object {
        suspend fun current(status: StatusRepository, copy: StatusCopy): WidgetModel = from(status.view.first(), copy)

        fun follow(views: Flow<StatusView>, copy: StatusCopy): Flow<WidgetModel> =
            views.map { from(it, copy) }.distinctUntilChanged()

        /** Progress is floored to a 10-point step so the widget redraws at most ten times per upload. */
        fun from(view: StatusView, copy: StatusCopy): WidgetModel {
            val floored = view.progress?.percent?.let { it / 10 * 10 }
            val shown = view.copy(progress = floored?.let { Progress(it.toLong(), 100L) })
            return WidgetModel(
                modeOn = view.snapshot.modeOn,
                projectHeading = copy.projectHeading(),
                projectLabel = copy.projectLabel(view),
                hasProject = view.snapshot.project != null,
                column = copy.statusColumn(shown),
                action = copy.widgetAction(view),
            )
        }
    }
}
