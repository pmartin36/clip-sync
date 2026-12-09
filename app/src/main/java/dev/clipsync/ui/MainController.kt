package dev.clipsync.ui

import dev.clipsync.app.AppGraph
import dev.clipsync.commands.Commands
import dev.clipsync.core.Clock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.mode.ModeResult
import dev.clipsync.sftp.RemoteFile
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.StatusColumn
import dev.clipsync.status.StatusText
import dev.clipsync.status.SyncRunState
import dev.clipsync.status.WidgetAction
import dev.clipsync.tagging.UntagResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class MainNav { NONE, PICKER, CAMERA }

data class DeletePrompt(val project: String?, val name: String, val text: String)

data class MainState(
    val modeOn: Boolean,
    val projectHeading: String,
    val projectLabel: String,
    val column: StatusColumn,
    val pill: StatusText,
    val showSync: Boolean,
    val statusAction: WidgetAction,
    val library: Library,
    val refreshing: Boolean,
    val deletePrompt: DeletePrompt?,
)

class MainController(
    private val commands: Commands,
    private val status: StatusRepository,
    private val settings: SettingsRepository,
    private val items: TaggedItemDao,
    private val library: LibraryModel,
    private val clock: Clock,
    private val listFiles: suspend (String) -> RemoteResult<List<RemoteFile>>,
    private val deleteFile: suspend (String, String) -> RemoteResult<Unit>,
) {
    private data class Listing(val project: String, val result: RemoteResult<List<RemoteFile>>, val lastOkMillis: Long?)
    private data class UiPart(val refreshing: Boolean = false, val deletePrompt: DeletePrompt? = null)

    private val listing = MutableStateFlow<Listing?>(null)
    private val ui = MutableStateFlow(UiPart())
    private val refreshLock = Mutex()

    private val projectItems: Flow<Pair<String?, List<TaggedItem>>> = status.view
        .map { it.snapshot.project }
        .distinctUntilChanged()
        .flatMapLatest { p -> if (p == null) flowOf(p to emptyList()) else items.byProject(p).map { p to it } }

    val state: Flow<MainState> = combine(status.view, settings.settings, projectItems, listing, ui) { view, cfg, scoped, list, part ->
        val snap = view.snapshot
        val current = list?.takeIf { it.project == snap.project }
        val copy = library.statusCopy
        val showSync = snap.pendingCount > 0 && snap.currentUpload == null && snap.syncRunState != SyncRunState.RUNNING
        val action = copy.widgetAction(view)
        MainState(
            modeOn = snap.modeOn,
            projectHeading = copy.projectHeading(),
            projectLabel = copy.projectLabel(view),
            column = copy.statusColumn(view),
            pill = copy.pill(view),
            showSync = showSync,
            statusAction = if (action == WidgetAction.NONE && showSync) WidgetAction.SYNC else action,
            library = library.build(scoped.second, current?.result, current?.lastOkMillis, view, cfg),
            refreshing = part.refreshing,
            deletePrompt = part.deletePrompt,
        )
    }

    suspend fun refresh() {
        refreshLock.withLock {
            val project = status.view.first().snapshot.project ?: return
            val result = listFiles(project)
            val previousOk = listing.value?.takeIf { it.project == project }?.lastOkMillis
            listing.value = Listing(project, result, if (result is RemoteResult.Ok) clock.now() else previousOk)
        }
    }

    suspend fun pullRefresh() {
        ui.update { it.copy(refreshing = true) }
        try {
            refresh()
        } finally {
            ui.update { it.copy(refreshing = false) }
        }
    }

    suspend fun watchDone() {
        var prev: Pair<String?, List<TaggedItem>>? = null
        projectItems.collect { now ->
            val before = prev
            prev = now
            if (before != null && before.first == now.first && becameDone(before.second, now.second)) refresh()
        }
    }

    suspend fun play(): MainNav = withContext(NonCancellable) {
        when (commands.startMode()) {
            ModeResult.NO_PROJECT -> MainNav.PICKER
            ModeResult.STARTED -> MainNav.CAMERA
            ModeResult.ALREADY_ON -> MainNav.NONE
        }
    }

    suspend fun stop(): Unit = withContext(NonCancellable) { commands.stopMode() }

    suspend fun sync(): Unit = withContext(NonCancellable) { commands.syncNow() }

    suspend fun uploadNow(): Unit = withContext(NonCancellable) { commands.uploadNow() }

    suspend fun tapRow(row: LibraryRow) {
        val id = row.itemId ?: return
        if (row.tapRetries) withContext(NonCancellable) { commands.retry(id) }
    }

    suspend fun onAction(row: LibraryRow, action: RowAction) {
        when (action) {
            RowAction.UNTAG -> {
                val id = row.itemId ?: return
                withContext(NonCancellable) {
                    if (commands.untag(id) == UntagResult.REMOVED && row.hasRemoteFile) refresh()
                }
            }
            RowAction.RETRY -> row.itemId?.let { id -> withContext(NonCancellable) { commands.retry(id) } }
            RowAction.DELETE_REMOTE -> {
                val project = status.view.first().snapshot.project
                ui.update {
                    it.copy(deletePrompt = DeletePrompt(project, row.name, MainCopy.deleteQuestion(row.name)))
                }
            }
        }
    }

    fun cancelDelete() {
        ui.update { it.copy(deletePrompt = null) }
    }

    suspend fun confirmDelete() {
        val prompt = ui.value.deletePrompt ?: return
        withContext(NonCancellable) {
            val project = prompt.project
            ui.update { it.copy(deletePrompt = null) }
            if (project != null) {
                deleteFile(project, prompt.name)
                refresh()
            }
        }
    }

    companion object {
        fun from(graph: AppGraph, commands: Commands): MainController = MainController(
            commands, graph.status, graph.settings, graph.taggedItemDao,
            LibraryModel(graph.formatters, graph.statusCopy), graph.clock,
            graph.remoteOps::listFiles, graph.remoteOps::deleteFile,
        )

        internal fun becameDone(before: List<TaggedItem>, after: List<TaggedItem>): Boolean {
            val wasDone = before.associate { it.id to (it.state == ItemState.DONE) }
            return after.any { it.state == ItemState.DONE && wasDone[it.id] == false }
        }
    }
}
