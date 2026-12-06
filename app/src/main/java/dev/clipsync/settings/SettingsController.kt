package dev.clipsync.settings

import dev.clipsync.app.AppGraph
import dev.clipsync.commands.Commands
import dev.clipsync.core.Clock
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.SettingsRepository
import dev.clipsync.sftp.ProbeResult
import dev.clipsync.ssh.ForgetHostKey
import dev.clipsync.status.StatusCopy
import dev.clipsync.ui.format.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class SettingsView(
    val form: SettingsState,
    val allowMobileData: Boolean,
    val tagPhotos: Boolean,
    val testing: Boolean,
    val rows: List<ProbeRow>?,
    val keyLine: String?,
)

class SettingsController(
    private val commands: Commands,
    private val settings: SettingsRepository,
    private val forget: ForgetHostKey,
    private val clock: Clock,
    private val probe: suspend () -> ProbeResult,
    private val statusCopy: StatusCopy,
    private val formatters: Formatters,
    private val publicKeyLine: () -> String,
) {
    private val form = MutableStateFlow<SettingsState?>(null)
    private val keyLine = MutableStateFlow<String?>(null)
    private val running = MutableStateFlow(false)

    val testing: StateFlow<Boolean> = running.asStateFlow()

    val view: Flow<SettingsView?> = combine(form, settings.settings, running, keyLine) { f, s, busy, key ->
        f?.let {
            val shown = it.copy(trustedFingerprint = s.trustedHostKeyFingerprint, autoOffDelay = s.autoOffDelay)
            SettingsView(
                shown, s.allowMobileData, s.tagPhotos, busy,
                shown.probe?.let { r -> SettingsState.probeRows(r, statusCopy, formatters) }, key,
            )
        }
    }

    suspend fun load() {
        form.value = SettingsState.from(settings.current())
        keyLine.value = withContext(Dispatchers.IO) { publicKeyLine() }
    }

    fun keyLine(): String = keyLine.value ?: publicKeyLine()

    fun onFieldChanged(field: SettingsField, text: String) {
        form.update { it?.with(field, text) }
    }

    suspend fun onFieldFocusLost(field: SettingsField): Unit = withContext(NonCancellable) {
        form.value?.save(field, settings)
        Unit
    }

    suspend fun testConnection() {
        if (!running.compareAndSet(false, true)) return
        try {
            withContext(NonCancellable) { form.value?.saveAll(settings) }
            val result = probe()
            val at = clock.now()
            form.update { it?.copy(probe = result, testedAtMillis = at) }
        } finally {
            running.value = false
        }
    }

    suspend fun forgetHostKey(): Unit = withContext(NonCancellable) { forget() }

    suspend fun onAllowMobileDataChanged(on: Boolean): Unit = withContext(NonCancellable) {
        commands.setAllowMobileData(on)
    }

    suspend fun onTagPhotosChanged(on: Boolean): Unit = withContext(NonCancellable) { commands.setTagPhotos(on) }

    suspend fun onAutoOffDelayChanged(delay: AutoOffDelay): Unit = withContext(NonCancellable) {
        commands.setAutoOffDelay(delay)
    }

    suspend fun onStop(): Unit = withContext(NonCancellable) {
        form.value?.saveAll(settings)
        Unit
    }

    fun lastTestHeader(): String? =
        form.value?.testedAtMillis?.let { SettingsState.lastTestHeader(it, formatters) }

    private fun SettingsState.with(field: SettingsField, text: String): SettingsState = when (field) {
        SettingsField.USERNAME -> copy(username = text)
        SettingsField.PROJECTS_FOLDER -> copy(projectsFolder = text)
        SettingsField.PRIMARY -> copy(primary = text)
        SettingsField.BACKUP -> copy(backup = text)
        SettingsField.PORT -> copy(port = text)
    }

    companion object {
        fun from(graph: AppGraph, commands: Commands): SettingsController = SettingsController(
            commands, graph.settings, graph.forgetHostKey, graph.clock, { graph.connectionProbe.run() },
            graph.statusCopy, graph.formatters, { graph.identity.publicKeyLine() },
        )
    }
}
