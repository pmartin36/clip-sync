package dev.clipsync.settings

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SettingsIntentsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun shareIsChooserWrappingSendText() {
        val i = SettingsIntents.share("ssh-ed25519 AAA clip-sync")
        assertEquals(Intent.ACTION_CHOOSER, i.action)
        @Suppress("DEPRECATION")
        val inner = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("text/plain", inner.type)
        assertEquals("ssh-ed25519 AAA clip-sync", inner.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun batteryIntentTargetsPackage() {
        val i = SettingsIntents.ignoreBatteryOptimizations("dev.clipsync")
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, i.action)
        assertEquals("package:dev.clipsync", i.data.toString())
    }

    @Test fun batteryUnrestrictedFollowsPowerManager() {
        val pm = shadowOf(context.getSystemService(PowerManager::class.java))
        pm.setIgnoringBatteryOptimizations(context.packageName, false)
        assertFalse(SettingsIntents.batteryUnrestricted(context))
        pm.setIgnoringBatteryOptimizations(context.packageName, true)
        assertTrue(SettingsIntents.batteryUnrestricted(context))
    }
}
