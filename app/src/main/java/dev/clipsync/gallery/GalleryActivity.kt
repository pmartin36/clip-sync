package dev.clipsync.gallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import dev.clipsync.app.AppGraphs
import dev.clipsync.data.ProjectName
import dev.clipsync.platform.Thumbnails
import dev.clipsync.ui.theme.ClipSyncTheme
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dev.clipsync.ui.theme.SystemBars

class GalleryActivity : ComponentActivity() {
    internal lateinit var controller: GalleryController
    private val adding = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        SystemBars.install(this)
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { finish() }
        controller = GalleryController.from(AppGraphs.get(this))
        val thumbnails = Thumbnails.forResolver(contentResolver)
        lifecycleScope.launch { controller.load() }
        lifecycleScope.launch {
            controller.finished.first { it }
            finish()
        }
        setContent {
            ClipSyncTheme {
                val view by controller.view.collectAsState(initial = null)
                val sheet by controller.sheet.collectAsState(initial = null)
                view?.let {
                    GalleryScreen(
                        view = it,
                        sheet = sheet,
                        thumbnails = thumbnails,
                        onBack = ::finish,
                        onOpenSheet = ::openSheet,
                        onCloseSheet = controller::closeSheet,
                        onFilters = ::setFilters,
                        onToggle = ::toggle,
                        onToggleDay = ::toggleDay,
                        onPick = ::pickTarget,
                        onCreate = ::createTarget,
                        onAdd = ::add,
                    )
                }
            }
        }
    }

    override fun onRestart() {
        super.onRestart()
        lifecycleScope.launch { controller.load() }
    }

    internal fun toggle(id: Long) {
        lifecycleScope.launch { controller.toggle(id) }
    }

    internal fun toggleDay(day: LocalDate) {
        lifecycleScope.launch { controller.toggleDay(day) }
    }

    internal fun setFilters(f: GalleryFilters) {
        lifecycleScope.launch { controller.setFilters(f) }
    }

    internal fun pickTarget(name: ProjectName) {
        lifecycleScope.launch { controller.pick(name) }
    }

    internal fun createTarget(name: ProjectName) {
        lifecycleScope.launch { controller.create(name) }
    }

    internal fun openSheet() {
        lifecycleScope.launch { controller.openSheet() }
    }

    internal fun add() {
        if (adding.compareAndSet(false, true)) {
            lifecycleScope.launch { if (!controller.add()) adding.set(false) }
        }
    }
}
