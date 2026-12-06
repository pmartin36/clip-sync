package dev.clipsync.ui

import android.content.Context
import android.content.Intent
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity

object ScreenIntents {
    fun settings(context: Context): Intent = launch(context, SettingsActivity::class.java)
    fun picker(context: Context): Intent = launch(context, PickerActivity::class.java)

    private fun launch(context: Context, cls: Class<*>): Intent =
        Intent(context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
