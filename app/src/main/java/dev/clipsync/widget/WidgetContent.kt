package dev.clipsync.widget

import android.content.Context
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.clipsync.R
import dev.clipsync.status.StatusText
import dev.clipsync.ui.theme.Palette
import dev.clipsync.ui.theme.TokenColors

private val NAME_SIZE = 15.sp
private val SUB_SIZE = 9.5.sp

private fun action(context: Context, target: WidgetTarget): Action {
    val intent = WidgetTaps.intent(context, target)
    return if (target.opensActivity) actionStartActivity(intent) else actionSendBroadcast(intent)
}

private fun tint(color: Color) = ColorFilter.tint(ColorProvider(color))

@Composable
fun WidgetContent(model: WidgetModel, context: Context) {
    Box(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(28.dp)
            .background(Palette.Surface).clickable(action(context, WidgetTaps.body(model))),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayStop(model, context)
            Spacer(GlanceModifier.width(14.dp))
            Project(model, context)
            Spacer(GlanceModifier.width(11.dp))
            Box(GlanceModifier.width(1.dp).height(48.dp).background(Palette.Divider)) {}
            Spacer(GlanceModifier.width(11.dp))
            Status(model, context)
        }
        Image(
            provider = ImageProvider(R.drawable.ic_widget_wordmark),
            contentDescription = null,
            modifier = GlanceModifier.padding(top = 8.dp),
            colorFilter = tint(Palette.Label),
        )
    }
}

@Composable
private fun PlayStop(model: WidgetModel, context: Context) {
    val left = WidgetTaps.left(model)
    Box(
        modifier = GlanceModifier.size(60.dp).background(ImageProvider(left.background)).clickable(action(context, left.target)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(left.icon),
            contentDescription = null,
            modifier = GlanceModifier.size(if (model.modeOn) 25.dp else 32.dp),
            colorFilter = tint(Color.White),
        )
    }
}

/** The heading and name are one native layout so a long name ellipsizes while its chevron stays visible. */
@Composable
private fun RowScope.Project(model: WidgetModel, context: Context) {
    val views = RemoteViews(context.packageName, R.layout.widget_project).apply {
        setTextViewText(R.id.widget_project_heading, model.projectHeading)
        setTextViewText(R.id.widget_project_name, model.projectLabel)
    }
    Box(modifier = GlanceModifier.defaultWeight().clickable(action(context, WidgetTaps.project(model)))) {
        AndroidRemoteViews(views, modifier = GlanceModifier.fillMaxWidth())
    }
}

@Composable
private fun RowScope.Status(model: WidgetModel, context: Context) {
    val col = model.column
    Column(modifier = GlanceModifier.defaultWeight().clickable(action(context, WidgetTaps.status(model)))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (col.recordingDot) {
                Box(GlanceModifier.size(6.dp).cornerRadius(3.dp).background(Palette.Record)) {}
                Spacer(GlanceModifier.width(5.dp))
            }
            Text(
                text = col.main.text,
                style = TextStyle(color = color(col.main), fontSize = NAME_SIZE, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
        }
        val pct = col.progressPercent
        val sub = col.sub
        if (pct != null) {
            Spacer(GlanceModifier.height(7.dp))
            LinearProgressIndicator(
                progress = pct / 100f,
                modifier = GlanceModifier.fillMaxWidth().height(4.dp),
                color = ColorProvider(Palette.Accent),
                backgroundColor = ColorProvider(Palette.Border),
            )
        } else if (sub != null) {
            Spacer(GlanceModifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (col.check) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_picker_check),
                        contentDescription = null,
                        modifier = GlanceModifier.size(10.dp),
                        colorFilter = tint(Palette.Success),
                    )
                    Spacer(GlanceModifier.width(3.dp))
                }
                Text(text = sub.text, style = TextStyle(color = color(sub), fontSize = SUB_SIZE), maxLines = 1)
            }
        }
    }
}

private fun color(t: StatusText) = ColorProvider(TokenColors.color(t.color))
