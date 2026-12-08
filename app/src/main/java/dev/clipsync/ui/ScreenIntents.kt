package dev.clipsync.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.clipsync.camera.StartModeActivity
import dev.clipsync.gallery.GalleryActivity
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity

object ScreenIntents {
    fun main(context: Context): Intent = launch(context, MainActivity::class.java)
    fun settings(context: Context): Intent = launch(context, SettingsActivity::class.java)
    fun picker(context: Context): Intent = launch(context, PickerActivity::class.java)
    fun startMode(context: Context): Intent = launch(context, StartModeActivity::class.java)

    fun gallery(context: Context): Intent = launch(context, GalleryActivity::class.java)

    fun appDetails(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun launch(context: Context, cls: Class<*>): Intent =
        Intent(context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
