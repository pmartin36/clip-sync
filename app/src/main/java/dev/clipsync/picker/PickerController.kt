package dev.clipsync.picker

import dev.clipsync.app.AppGraph
import dev.clipsync.commands.Commands
import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.sftp.RemoteOps
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.ui.format.Formatters
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

class PickerController(
    private val remoteOps: RemoteOps,
    private val commands: Commands,
    private val projectCache: ProjectCacheDao,
    private val settings: SettingsRepository,
    private val formatters: Formatters,
    private val clock: Clock,
) {
    private val offline = MutableStateFlow(false)
    private val fieldText = MutableStateFlow("")
    private val done = MutableStateFlow(false)

    val state: Flow<PickerState> =
        combine(projectCache.all(), settings.settings, offline, fieldText) { entries, s, off, text ->
            PickerState(s.projectsFolder, PickerState.rows(entries, s.currentProject, formatters), off, text)
        }.distinctUntilChanged()
    val finished: StateFlow<Boolean> = done

    fun setFieldText(text: String) {
        fieldText.value = text
    }

    suspend fun refresh() {
        offline.value = remoteOps.listProjects() !is RemoteResult.Ok
    }

    suspend fun create(name: ProjectName): Unit = withContext(NonCancellable) {
        val result = remoteOps.createProject(name)
        val now = clock.now()
        projectCache.upsert(ProjectCacheEntry(name.value, 0, now, now, result !is RemoteResult.Ok))
        commands.changeProject(name)
        done.value = true
    }

    suspend fun pick(name: ProjectName): Unit = withContext(NonCancellable) {
        commands.changeProject(name)
        done.value = true
    }

    companion object {
        fun from(graph: AppGraph, commands: Commands) = PickerController(
            graph.remoteOps, commands, graph.projectCacheDao, graph.settings, graph.formatters, graph.clock)
    }
}
