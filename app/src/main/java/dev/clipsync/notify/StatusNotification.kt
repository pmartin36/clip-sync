package dev.clipsync.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.clipsync.R
import dev.clipsync.commands.CommandActions
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.status.NotificationAction
import dev.clipsync.ui.MainActivity

object StatusNotification {
    const val NOTIFICATION_ID = 1
    const val CHANNEL_ID = "clip_sync_status"

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, "Clip Sync status", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun build(context: Context, model: NotificationModel): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clip)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setContentTitle(model.title)
            .setContentText(model.text)
            .setContentIntent(activity(context, 0, MainActivity::class.java))
        model.whenMillis?.let { builder.setWhen(it) }
        model.progress?.let { builder.setProgress(100, it.percent, false) }
        model.actions.forEachIndexed { i, action ->
            builder.addAction(0, model.actionLabels[i], intentFor(context, action))
        }
        return builder.build()
    }

    private fun intentFor(context: Context, action: NotificationAction): PendingIntent = when (action) {
        NotificationAction.STOP -> CommandActions.pendingIntent(context, CommandActions.STOP_MODE)
        NotificationAction.UNTAG_LAST -> CommandActions.pendingIntent(context, CommandActions.UNTAG_LAST)
        NotificationAction.UPLOAD_NOW -> CommandActions.pendingIntent(context, CommandActions.UPLOAD_NOW)
        NotificationAction.STOP_SYNC -> CommandActions.pendingIntent(context, CommandActions.STOP_SYNC)
        NotificationAction.CHANGE_PROJECT -> activity(context, 1, PickerActivity::class.java)
        NotificationAction.OPEN_SETTINGS -> activity(context, 2, SettingsActivity::class.java)
    }

    private fun activity(context: Context, code: Int, cls: Class<*>): PendingIntent =
        PendingIntent.getActivity(
            context,
            code,
            Intent(context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
