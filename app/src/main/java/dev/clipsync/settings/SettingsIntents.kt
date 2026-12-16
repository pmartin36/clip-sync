package dev.clipsync.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager

object SettingsIntents {
    fun share(keyLine: String): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, keyLine), null,
    )

    fun ignoreBatteryOptimizations(packageName: String): Intent = Intent(
        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"),
    )

    fun manageMedia(packageName: String): Intent = Intent(
        android.provider.Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:$packageName"),
    )

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}
