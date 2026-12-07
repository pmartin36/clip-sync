package dev.clipsync.gallery

import dev.clipsync.app.AppGraph
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.picker.PickerState
import dev.clipsync.picker.ProjectCreation
import dev.clipsync.sftp.RemoteOps
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.tagging.ManualAdd
import dev.clipsync.tagging.MediaSource
import dev.clipsync.ui.format.Formatters
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class GalleryView(val state: GalleryState, val days: List<GalleryDay>, val sheetOpen: Boolean)

class GalleryController(
    private val media: MediaSource,
    private val items: TaggedItemDao,
    private val manualAdd: ManualAdd,
    private val creation: ProjectCreation,
    private val remoteOps: RemoteOps,
    private val projectCache: ProjectCacheDao,
    private val settings: SettingsRepository,
    private val formatters: Formatters,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val current = MutableStateFlow<GalleryState?>(null)
    private val sheetOpen = MutableStateFlow(false)
    private val sheetOffline = MutableStateFlow(false)
    private val done = MutableStateFlow(false)
    private val loadLock = Mutex()

    val state: StateFlow<GalleryState?> = current
    val view: Flow<GalleryView?> = combine(current, sheetOpen) { s, open ->
        s?.let { GalleryView(it, it.days(formatters), open) }
    }
    val sheet: Flow<PickerState> =
        combine(current.filterNotNull().map { it.target }.distinctUntilChanged(), projectCache.all(), settings.settings, sheetOffline) { target, entries, s, off ->
            PickerState(s.projectsFolder, PickerState.rows(entries, target, formatters), off, "", GalleryCopy::createHelper)
        }.distinctUntilChanged()
    val finished: StateFlow<Boolean> = done

    suspend fun load() = loadLock.withLock {
        val seed = current.value ?: GalleryState.initial(settings.current().currentProject)
        val f = seed.filters
        val all = withContext(io) { media.all(f.videos, f.photos) }
        val tags = GalleryTags.lookup(items, all.map { it.mediaStoreId })
        current.update { (it ?: seed).withMedia(all).withTags(tags) }
    }

    suspend fun setFilters(f: GalleryFilters) {
        val before = current.value?.filters
        current.update { it?.withFilters(f) }
        if (before == null || before.videos != f.videos || before.photos != f.photos) load()
    }

    suspend fun toggle(mediaStoreId: Long) = loadLock.withLock { current.update { it?.toggle(mediaStoreId) } }

    suspend fun toggleDay(day: LocalDate) = loadLock.withLock { current.update { it?.toggleDay(day, formatters) } }

    suspend fun openSheet() {
        sheetOpen.value = true
        sheetOffline.value = remoteOps.listProjects() !is RemoteResult.Ok
    }

    fun closeSheet() {
        sheetOpen.value = false
    }

    suspend fun pick(name: ProjectName) = loadLock.withLock { target(name) }

    suspend fun create(name: ProjectName) {
        pick(name)
        creation.create(name)
    }

    suspend fun add(): Boolean = loadLock.withLock {
        val s = current.value ?: return@withLock false
        val target = s.target ?: return@withLock false
        val selection = s.selection
        if (selection.isEmpty()) return@withLock false
        withContext(NonCancellable) { manualAdd.add(selection, target) }
        done.value = true
        true
    }

    private fun target(name: ProjectName) {
        current.update { it?.withTarget(name) }
        sheetOpen.value = false
    }

    companion object {
        fun from(graph: AppGraph) = GalleryController(
            graph.mediaSource, graph.taggedItemDao, graph.manualAdd, ProjectCreation.from(graph), graph.remoteOps,
            graph.projectCacheDao, graph.settings, graph.formatters)
    }
}
