package dev.clipsync.picker

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.clipsync.ClipSyncApp
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.data.ProjectName
import dev.clipsync.ui.ScreenIntents
import dev.clipsync.ui.theme.ClipSyncTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PickerActivity : ComponentActivity() {
    private lateinit var controller: PickerController
    private val busy = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.setDimAmount(SCRIM_DIM)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onBackPressedDispatcher.addCallback(this) { finish() }
        controller = PickerController.from(AppGraphs.get(this), CommandsGraph.commands(this))
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { controller.refresh() } }
        lifecycleScope.launch {
            controller.finished.first { it }
            finish()
        }
        setContent {
            ClipSyncTheme {
                val state by controller.state.collectAsState(initial = null)
                state?.let {
                    PickerSheet(
                        state = it,
                        onFieldTextChange = controller::setFieldText,
                        onCreate = ::create,
                        onPick = ::pick,
                        onOpenSettings = ::openSettings,
                        onDismiss = ::finish,
                    )
                }
            }
        }
    }

    internal fun openSettings() {
        startActivity(ScreenIntents.settings(this).apply { removeFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    internal fun pick(name: ProjectName) = once { controller.pick(name) }

    internal fun create(name: ProjectName) = once { controller.create(name) }

    private fun once(block: suspend () -> Unit) {
        if (busy.compareAndSet(false, true)) ClipSyncApp.appScope.launch { block() }
    }

    private companion object {
        const val SCRIM_DIM = 0.55f
    }
}
