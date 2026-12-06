package dev.clipsync.widget

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import dev.clipsync.app.AppGraphs

class ClipWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val g = AppGraphs.get(context)
        val initial = WidgetModel.current(g.status, g.statusCopy)
        val models = WidgetModel.follow(g.status.view, g.statusCopy)
        provideContent {
            val model by models.collectAsState(initial)
            WidgetContent(model, context)
        }
    }
}

class ClipWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ClipWidget()
}
