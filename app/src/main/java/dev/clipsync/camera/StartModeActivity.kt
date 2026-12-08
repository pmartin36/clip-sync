package dev.clipsync.camera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.mode.ModeResult
import dev.clipsync.ui.ScreenIntents
import dev.clipsync.ui.theme.SystemBars
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StartModeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        SystemBars.install(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val res = withContext(NonCancellable) { CommandsGraph.commands(this@StartModeActivity).startMode() }
            if (res == ModeResult.NO_PROJECT) startActivity(ScreenIntents.picker(this@StartModeActivity))
            else CameraLaunch.open(this@StartModeActivity)
            finish()
        }
    }
}
