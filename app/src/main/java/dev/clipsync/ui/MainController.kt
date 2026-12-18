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

/** [itemId] is set when the row is a clip already deleted from the phone: deleting it removes the clip entirely. */
data class DeletePrompt(val project: String?, val name: String, val text: String, val itemId: Long? = null)

data class PhonePrompt(val text: String, val request: PhoneDeleteRequest)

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
    val phonePrompt: PhonePrompt?,
    val phoneDelete: PhoneDeleteRequest?,
    val notice: String?,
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
    /** Ids of the given uploaded clips that are no longer on the phone, however they were deleted. */
    private val goneFromPhone: suspend (List<TaggedItem>) -> List<Long>,
) {
    private data class Listing(val project: String, val result: RemoteResult<List<RemoteFile>>, val lastOkMillis: Long?)
    private data class UiPart(
        val refreshing: Boolean = false,
        val deletePrompt: DeletePrompt? = null,
        val phonePrompt: PhonePrompt? = null,
        val phoneDelete: PhoneDeleteRequest? = null,
        val notice: String? = null,
    )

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
            phonePrompt = part.phonePrompt,
            phoneDelete = part.phoneDelete,
            notice = part.notice,
        )
    }

    suspend fun refresh() {
        fetchListing()
        markGoneFromPhone()
    }

    /** Uploaded clips deleted from the phone outside this app, or by a delete whose result never came back. */
    private suspend fun markGoneFromPhone() {
        val project = status.view.first().snapshot.project ?: return
        val onPhone = items.byProject(project).first().filter { it.state == ItemState.DONE && !it.phoneDeleted }
        if (onPhone.isEmpty()) return
        val gone = goneFromPhone(onPhone)
        if (gone.isNotEmpty()) withContext(NonCancellable) { commands.markPhoneDeleted(gone) }
    }

    private suspend fun fetchListing(): Listing? = refreshLock.withLock {
        val project = status.view.first().snapshot.project ?: return null
        val result = listFiles(project)
        val previousOk = listing.value?.takeIf { it.project == project }?.lastOkMillis
        Listing(project, result, if (result is RemoteResult.Ok) clock.now() else previousOk).also { listing.value = it }
    }

    /** Items of the current project (only [itemId] when given) whose phone copy may go, checked against a fresh listing. */
    private suspend fun verifiedForPhoneDelete(itemId: Long?): List<TaggedItem>? {
        val fresh = fetchListing() ?: return null
        val remote = (fresh.result as? RemoteResult.Ok)?.value ?: return null
        val locals = items.byProject(fresh.project).first().filter { itemId == null || it.id == itemId }
        return PhoneDeletion.eligible(locals, remote)
    }

    /** Free up space: every clip of the project whose upload checks out, behind one confirmation. */
    suspend fun freeUpSpace() {
        val ok = verifiedForPhoneDelete(null)
        val text = when {
            ok == null -> MainCopy.NOT_REACHABLE
            ok.isEmpty() -> MainCopy.NOTHING_TO_FREE
            else -> null
        }
        if (ok == null || text != null) {
            ui.update { it.copy(notice = text) }
            return
        }
        val f = library.formatters
        val prompt = PhonePrompt(MainCopy.freeQuestion(ok.size, f.clipCount(ok.size), f.size(ok.sumOf { it.sizeBytes })), PhoneDeletion.request(ok))
        ui.update { it.copy(phonePrompt = prompt) }
    }

    fun confirmPhonePrompt() {
        ui.update { it.copy(phonePrompt = null, phoneDelete = it.phonePrompt?.request) }
    }

    fun cancelPhonePrompt() {
        ui.update { it.copy(phonePrompt = null) }
    }

    /** The activity took [PhoneDeleteRequest] and handed it to Android. */
    fun phoneDeleteLaunched() {
        ui.update { it.copy(phoneDelete = null) }
    }

    /** Android deleted the phone copies of [itemIds]. */
    suspend fun phoneDeleted(itemIds: List<Long>) {
        if (itemIds.isNotEmpty()) withContext(NonCancellable) { commands.markPhoneDeleted(itemIds) }
    }

    fun dismissNotice() {
        ui.update { it.copy(notice = null) }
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
            RowAction.DELETE_PHONE -> {
                val id = row.itemId ?: return
                val ok = verifiedForPhoneDelete(id)
                ui.update {
                    when {
                        ok == null -> it.copy(notice = MainCopy.NOT_REACHABLE)
                        ok.isEmpty() -> it.copy(notice = MainCopy.notOnMachine(row.name))
                        else -> it.copy(phoneDelete = PhoneDeletion.request(ok))
                    }
                }
            }
            RowAction.DELETE_REMOTE -> {
                val project = status.view.first().snapshot.project
                val prompt = if (row.phoneDeleted && row.itemId != null) {
                    DeletePrompt(project, row.name, MainCopy.deleteLastCopyQuestion(row.name), row.itemId)
                } else {
                    DeletePrompt(project, row.name, MainCopy.deleteQuestion(row.name))
                }
                ui.update { it.copy(deletePrompt = prompt) }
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
            when {
                prompt.itemId != null -> {
                    commands.untag(prompt.itemId)
                    refresh()
                }
                project != null -> {
                    deleteFile(project, prompt.name)
                    refresh()
                }
            }
        }
    }

    companion object {
        fun from(
            graph: AppGraph,
            commands: Commands,
            goneFromPhone: suspend (List<TaggedItem>) -> List<Long>,
        ): MainController = MainController(
            commands, graph.status, graph.settings, graph.taggedItemDao,
            LibraryModel(graph.formatters, graph.statusCopy), graph.clock,
            graph.remoteOps::listFiles, graph.remoteOps::deleteFile, goneFromPhone,
        )

        internal fun becameDone(before: List<TaggedItem>, after: List<TaggedItem>): Boolean {
            val wasDone = before.associate { it.id to (it.state == ItemState.DONE) }
            return after.any { it.state == ItemState.DONE && wasDone[it.id] == false }
        }
    }
}
