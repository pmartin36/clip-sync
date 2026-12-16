package dev.clipsync.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.platform.PhoneMedia
import dev.clipsync.ui.theme.ClipSyncTheme
import kotlinx.coroutines.launch
import dev.clipsync.ui.theme.SystemBars

class SettingsActivity : ComponentActivity() {
    internal lateinit var controller: SettingsController
    internal var batteryUnrestricted by mutableStateOf(false)
        private set
    internal val batteryLabel: String
        get() = if (batteryUnrestricted) SettingsCopy.BATTERY_ON else SettingsCopy.BATTERY_TURN_ON

    internal var manageMedia by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        SystemBars.install(this)
        super.onCreate(savedInstanceState)
        controller = SettingsController.from(AppGraphs.get(this), CommandsGraph.commands(this))
        lifecycleScope.launch { controller.load() }
        setContent {
            ClipSyncTheme {
                val view by controller.view.collectAsState(initial = null)
                view?.let {
                    SettingsScreen(
                        view = it,
                        header = controller::lastTestHeader,
                        batteryLabel = batteryLabel,
                        batteryOn = batteryUnrestricted,
                        onBack = ::back,
                        onFieldChanged = controller::onFieldChanged,
                        onFieldFocusLost = { f -> run { controller.onFieldFocusLost(f) } },
                        onTestConnection = { run { controller.testConnection() } },
                        onCopy = ::copyKey,
                        onShare = ::shareKey,
                        onForget = { run { controller.forgetHostKey() } },
                        onAllowMobileData = { on -> run { controller.onAllowMobileDataChanged(on) } },
                        onBatteryTurnOn = ::requestBatteryExemption,
                        manageMediaOn = manageMedia,
                        onManageMediaTurnOn = ::requestManageMedia,
                        onTagPhotos = { on -> run { controller.onTagPhotosChanged(on) } },
                        onAutoOff = { d: AutoOffDelay -> run { controller.onAutoOffDelayChanged(d) } },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batteryUnrestricted = SettingsIntents.batteryUnrestricted(this)
        manageMedia = PhoneMedia.canDeleteWithoutAsking(this)
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch { controller.onStop() }
    }

    internal fun back() = finish()

    internal fun copyKey() {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(SettingsCopy.PHONE_KEY, controller.keyLine()))
    }

    internal fun shareKey() = startActivity(SettingsIntents.share(controller.keyLine()))

    internal fun requestManageMedia() = startActivity(SettingsIntents.manageMedia(packageName))

    internal fun requestBatteryExemption() = startActivity(SettingsIntents.ignoreBatteryOptimizations(packageName))

    private fun run(block: suspend () -> Unit) {
        lifecycleScope.launch { block() }
    }
}
