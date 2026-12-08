package dev.clipsync.widget

import android.content.Context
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
import dev.clipsync.status.ColorToken
import dev.clipsync.ui.theme.Palette
import dev.clipsync.ui.theme.TokenColors

private val WarningFill = Color(0xFF4A2A2C)

private fun action(context: Context, target: WidgetTarget): Action {
    val intent = WidgetTaps.intent(context, target)
    return if (target.opensActivity) actionStartActivity(intent) else actionSendBroadcast(intent)
}

@Composable
fun WidgetContent(model: WidgetModel, context: Context) {
    val left = WidgetTaps.left(model)
    val right = WidgetTaps.right(model)
    Row(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(28.dp)
            .background(Palette.Surface).clickable(action(context, WidgetTaps.body(model)))
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = GlanceModifier.size(60.dp).cornerRadius(30.dp)
                .background(if (model.modeOn) Palette.Record else Palette.Accent)
                .clickable(action(context, left.target)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(left.icon),
                contentDescription = null,
                modifier = GlanceModifier.size(if (model.modeOn) 22.dp else 26.dp),
                colorFilter = ColorFilter.tint(ColorProvider(if (model.modeOn) Color.White else Palette.OnAccent)),
            )
        }
        Spacer(GlanceModifier.width(14.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(
                modifier = GlanceModifier.clickable(action(context, WidgetTaps.project(model))),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = model.projectLabel,
                    style = TextStyle(color = ColorProvider(Palette.Text), fontSize = 16.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                )
                Spacer(GlanceModifier.width(4.dp))
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_chevron),
                    contentDescription = null,
                    modifier = GlanceModifier.size(16.dp),
                    colorFilter = ColorFilter.tint(ColorProvider(Palette.Text)),
                )
            }
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = model.status.text,
                style = TextStyle(color = ColorProvider(TokenColors.color(model.status.color)), fontSize = 13.sp),
                maxLines = 1,
            )
            val pct = model.progressPercent
            if (pct != null) {
                Spacer(GlanceModifier.height(4.dp))
                LinearProgressIndicator(
                    progress = pct / 100f,
                    modifier = GlanceModifier.fillMaxWidth().height(4.dp),
                    color = ColorProvider(Palette.Accent),
                    backgroundColor = ColorProvider(Palette.Border),
                )
            }
        }
        if (right != null) {
            Spacer(GlanceModifier.width(14.dp))
            val tap = GlanceModifier.size(44.dp).clickable(action(context, right.target))
            if (right.target == WidgetTarget.OpenSettings) {
                Box(
                    modifier = tap.cornerRadius(22.dp).background(WarningFill),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(right.icon),
                        contentDescription = null,
                        modifier = GlanceModifier.size(20.dp),
                        colorFilter = ColorFilter.tint(ColorProvider(TokenColors.color(ColorToken.DANGER))),
                    )
                }
            } else {
                Image(provider = ImageProvider(right.icon), contentDescription = null, modifier = tap)
            }
        }
    }
}
