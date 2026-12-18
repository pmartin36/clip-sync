package dev.clipsync.ui

import dev.clipsync.status.BlockedReason
import dev.clipsync.status.WidgetAction
import dev.clipsync.commands.Commands
import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFile
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.SyncRunState
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.testing.awaitLast
import dev.clipsync.testing.collecting
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainControllerTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(5_000_000L)
    private val upload = FakeUploadScheduler()
    private val modes = FakeModeScheduler()
    private val syncState = FakeSyncStateSource()
    private val graph by lazy { TestAppGraph(stores, clock = clock, uploadScheduler = upload, syncState = syncState) }
    private val closeables = mutableListOf<Closeable>()
    private val settings get() = stores.settingsRepository
    private val dao get() = stores.taggedItemDao
    private val listed = CopyOnWriteArrayList<String>()
    private var gate: CompletableDeferred<Unit>? = null
    private val goneIds = mutableSetOf<Long>()

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private val commands by lazy {
        Commands(
            graph.modeController, modes, upload, graph.untag, settings, graph.status,
            { null }, stores.sessionDao, dao, clock,
        )
    }

    private val controller by lazy {
        MainController(
            commands, graph.status, settings, dao, LibraryModel(graph.formatters, graph.statusCopy), clock,
            { p -> listed.add(p); gate?.await(); graph.remoteOps.listFiles(p) },
            { p, n -> graph.remoteOps.deleteFile(p, n) },
            { clips -> clips.filter { it.id in goneIds }.map { it.id } },
        )
    }

    private fun server() = TestSshServer("alice", graph.identity.publicKeyLine()).also { closeables.add(it) }
    private fun name(s: String) = ProjectName.parse(s)!!
    private fun folder(s: TestSshServer, project: String) = s.homePath().resolve("Videos/YouTube/$project")

    private suspend fun configure(s: TestSshServer) {
        settings.setUsername("alice"); settings.setPort(s.port)
        settings.setAddresses(listOf(Address("lan", s.host)))
        settings.setTrustedHostKeyFingerprint(s.fingerprint)
    }

    private suspend fun configureUnreachable() {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
    }

    private suspend fun item(
        id: Long, name: String, state: ItemState = ItemState.QUEUED, project: String = "ep3", size: Long = 100,
        attempts: Int = 0,
    ) = dao.insertIgnore(
        TaggedItem(
            id = id, mediaStoreId = id, contentUri = "content://media/$id", displayName = name, sizeBytes = size,
            dateAddedMillis = clock.now() - 1000 * id, mimeType = "video/mp4", durationMs = null, project = project,
            sessionId = null, state = state, bytesUploaded = 0, attempts = attempts,
            lastError = if (attempts > 0) "boom" else null, uploadedAt = null, routeUsed = null,
        ),
    )

    private suspend fun rowNamed(n: String): LibraryRow {
        val s = controller.state.first { st -> st.library.groups.any { g -> g.items.any { it.name == n } } }
        return s.library.groups.flatMap { it.items }.first { it.name == n }
    }

    private suspend fun awaitListed(n: Int) {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline && listed.size < n) withContext(Dispatchers.Default) { delay(10) }
        assertEquals(n, listed.size)
    }

    private suspend fun settle() = withContext(Dispatchers.Default) { delay(400) }

    private fun TestScope.startWatching() {
        backgroundScope.launch(Dispatchers.Default) { controller.watchDone() }
    }

    // refresh

    @Test fun refreshListsCurrentProjectOnce() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        controller.refresh()
        assertEquals(listOf("ep3"), listed.toList())
    }

    @Test fun refreshWithNoProjectListsNothing() = runTest {
        controller.refresh()
        assertEquals(emptyList<String>(), listed.toList())
    }

    @Test fun pullRefreshListsOnceAndClearsRefreshing() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        controller.pullRefresh()
        assertEquals(1, listed.size)
        val states = collecting(controller.state)
        assertFalse(states.awaitLast { true }.refreshing)
    }

    @Test fun refreshingIsTrueWhileListingIsSuspended() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        val g = CompletableDeferred<Unit>(); gate = g
        val states = collecting(controller.state)
        backgroundScope.launch(Dispatchers.Default) { controller.pullRefresh() }
        states.awaitLast { it.refreshing }
        g.complete(Unit)
        states.awaitLast { !it.refreshing }
    }

    // DONE watcher

    @Test fun itemBecomingDoneTriggersOneRefresh() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4")
        startWatching(); settle()
        dao.updateState(1, ItemState.DONE)
        awaitListed(1); settle()
        assertEquals(listOf("ep3"), listed.toList())
    }

    @Test fun otherProjectItemBecomingDoneDoesNotTrigger() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4", project = "other"); item(2, "b.mp4")
        startWatching(); settle()
        dao.updateState(1, ItemState.DONE); settle()
        assertEquals(0, listed.size)
        dao.updateState(2, ItemState.DONE)
        awaitListed(1); settle()
        assertEquals(1, listed.size)
    }

    @Test fun firstEmissionWithDoneItemDoesNotTrigger() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4", ItemState.DONE)
        startWatching(); settle()
        assertEquals(0, listed.size)
    }

    @Test fun becameDoneQueuedToDone() = assertTrue(becameDone(listOf(it(1, ItemState.QUEUED)), listOf(it(1, ItemState.DONE))))
    @Test fun becameDoneUploadingToDone() = assertTrue(becameDone(listOf(it(1, ItemState.UPLOADING)), listOf(it(1, ItemState.DONE))))
    @Test fun becameDoneDoneToDoneIsFalse() = assertFalse(becameDone(listOf(it(1, ItemState.DONE)), listOf(it(1, ItemState.DONE))))
    @Test fun becameDoneNewDoneItemIsFalse() = assertFalse(becameDone(emptyList(), listOf(it(1, ItemState.DONE))))
    @Test fun becameDoneRemovedItemIsFalse() = assertFalse(becameDone(listOf(it(1, ItemState.QUEUED)), emptyList()))

    private fun becameDone(a: List<TaggedItem>, b: List<TaggedItem>) = MainController.becameDone(a, b)
    private fun it(id: Long, state: ItemState) = TaggedItem(
        id = id, mediaStoreId = id, contentUri = "content://media/$id", displayName = "f$id.mp4", sizeBytes = 1,
        dateAddedMillis = 1, mimeType = "video/mp4", durationMs = null, project = "ep3", sessionId = null,
        state = state, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
    )

    // mode

    @Test fun playWithNoProjectOpensPickerAndDoesNotStart() = runTest {
        assertEquals(MainNav.PICKER, controller.play())
        assertNull(stores.sessionDao.active())
        assertTrue(modes.calls.none { it is ModeCall.Started })
    }

    @Test fun playWithProjectStartsModeOpensCameraAndStopStopsIt() = runTest {
        settings.setCurrentProject(name("ep3"))
        val states = collecting(controller.state)
        assertEquals(MainNav.CAMERA, controller.play())
        assertNotNull(stores.sessionDao.active())
        states.awaitLast { it.modeOn }
        controller.stop()
        assertNull(stores.sessionDao.active())
        states.awaitLast { !it.modeOn }
    }

    // sync

    @Test fun showSyncOnlyWithPendingAndNoUploadAndNoRun() = runTest {
        settings.setCurrentProject(name("ep3"))
        val states = collecting(controller.state)
        states.awaitLast { !it.showSync }
        item(1, "a.mp4")
        states.awaitLast { it.showSync }
        graph.status.setUploading(CurrentUpload(1, "a.mp4", "Primary"))
        states.awaitLast { !it.showSync }
        graph.status.clearUploading()
        states.awaitLast { it.showSync }
        syncState.set(SyncRunState.RUNNING)
        states.awaitLast { !it.showSync }
    }

    @Test fun statusTapSyncsWhenSyncIsOfferedOtherwiseNothing() = runTest {
        settings.setCurrentProject(name("ep3"))
        val states = collecting(controller.state)
        states.awaitLast { it.statusAction == WidgetAction.NONE }
        item(1, "a.mp4")
        states.awaitLast { it.showSync && it.statusAction == WidgetAction.SYNC }
        syncState.set(SyncRunState.RUNNING)
        states.awaitLast { it.statusAction == WidgetAction.NONE }
    }

    @Test fun statusTapOpensSettingsOnHostKeyChange() = runTest {
        settings.setCurrentProject(name("ep3"))
        val states = collecting(controller.state)
        graph.status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        states.awaitLast { it.statusAction == WidgetAction.OPEN_SETTINGS }
    }

    @Test fun uploadNowCallsCommands() = runTest {
        controller.uploadNow()
        assertTrue(stores.settingsRepository.current().uploadNowActive)
    }

    @Test fun syncCallsSyncNow() = runTest {
        controller.sync()
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
    }

    // row actions

    @Test fun tapOnFailedRowResetsToQueued() = runTest {
        settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4", ItemState.FAILED, attempts = 5)
        controller.tapRow(rowNamed("a.mp4"))
        val got = dao.byId(1)!!
        assertEquals(ItemState.QUEUED, got.state)
        assertEquals(0, got.attempts)
        assertNull(got.lastError)
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
    }

    @Test fun tapOnQueuedRowDoesNothing() = runTest {
        settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4")
        controller.tapRow(rowNamed("a.mp4"))
        assertEquals(0, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
        assertEquals(ItemState.QUEUED, dao.byId(1)!!.state)
    }

    @Test fun menuRetryResetsFailedItem() = runTest {
        settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4", ItemState.FAILED, attempts = 5)
        controller.onAction(rowNamed("a.mp4"), RowAction.RETRY)
        assertEquals(0, dao.byId(1)!!.attempts)
        assertEquals(1, upload.count(FakeUploadScheduler.Call.SYNC_NOW))
    }

    @Test fun menuUntagRemovesQueuedRow() = runTest {
        settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4")
        controller.onAction(rowNamed("a.mp4"), RowAction.UNTAG)
        assertNull(dao.byId(1))
        assertTrue(stores.exclusionDao.contains(1))
        val s = controller.state.first()
        assertTrue(s.library.groups.flatMap { it.items }.none { it.name == "a.mp4" })
    }

    @Test fun menuUntagOfMergedDoneRowRemovesRemoteAndLeavesNoGhost() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        val dir = folder(sv, "ep3"); Files.createDirectories(dir)
        Files.write(dir.resolve("a.mp4"), ByteArray(100))
        item(1, "a.mp4", ItemState.DONE, size = 100)
        controller.refresh()
        val row = controller.state.first { s -> s.library.groups.flatMap { it.items }.any { it.name == "a.mp4" && it.hasRemoteFile } }
            .library.groups.flatMap { it.items }.first { it.name == "a.mp4" }
        controller.onAction(row, RowAction.UNTAG)
        assertFalse(Files.exists(dir.resolve("a.mp4")))
        val s = controller.state.first()
        assertTrue(s.library.groups.flatMap { it.items }.none { it.name == "a.mp4" })
    }

    // delete from the editing machine

    private suspend fun remoteOnlyRow(sv: TestSshServer, file: String): LibraryRow {
        settings.setCurrentProject(name("ep3")); configure(sv)
        val dir = folder(sv, "ep3"); Files.createDirectories(dir)
        Files.write(dir.resolve(file), ByteArray(10))
        controller.refresh()
        return rowNamed(file)
    }

    @Test fun deleteActionOpensPromptWithoutRemoteChange() = runTest {
        val sv = server(); val row = remoteOnlyRow(sv, "b.mp4")
        controller.onAction(row, RowAction.DELETE_REMOTE)
        val s = controller.state.first { it.deletePrompt != null }
        assertEquals("Delete b.mp4 from the editing machine?", s.deletePrompt!!.text)
        assertEquals("b.mp4", s.deletePrompt!!.name)
        assertTrue(Files.exists(folder(sv, "ep3").resolve("b.mp4")))
    }

    @Test fun confirmDeleteRemovesFileAndRow() = runTest {
        val sv = server(); val row = remoteOnlyRow(sv, "b.mp4")
        controller.onAction(row, RowAction.DELETE_REMOTE)
        controller.confirmDelete()
        assertFalse(Files.exists(folder(sv, "ep3").resolve("b.mp4")))
        val s = controller.state.first()
        assertNull(s.deletePrompt)
        assertTrue(s.library.groups.flatMap { it.items }.none { it.name == "b.mp4" })
    }

    @Test fun cancelDeleteKeepsFileAndRow() = runTest {
        val sv = server(); val row = remoteOnlyRow(sv, "b.mp4")
        controller.onAction(row, RowAction.DELETE_REMOTE)
        controller.cancelDelete()
        assertTrue(Files.exists(folder(sv, "ep3").resolve("b.mp4")))
        val s = controller.state.first()
        assertNull(s.deletePrompt)
        assertTrue(s.library.groups.flatMap { it.items }.any { it.name == "b.mp4" })
    }

    @Test fun confirmDeleteAfterProjectChangeNeverDeletesFromTheNewProject() = runTest {
        val sv = server(); val row = remoteOnlyRow(sv, "b.mp4")
        val other = folder(sv, "ep4"); Files.createDirectories(other)
        Files.write(other.resolve("b.mp4"), ByteArray(10))
        controller.onAction(row, RowAction.DELETE_REMOTE)
        settings.setCurrentProject(name("ep4"))
        graph.status.view.first { it.snapshot.project == "ep4" }
        controller.confirmDelete()
        assertTrue(Files.exists(other.resolve("b.mp4")))
    }

    // listing failures and project switch

    @Test fun unreachableAfterOkListingKeepsLocalRowsAndNotesLastListed() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4")
        val dir = folder(sv, "ep3"); Files.createDirectories(dir)
        Files.write(dir.resolve("b.mp4"), ByteArray(10))
        controller.refresh()
        sv.close()
        controller.refresh()
        val s = controller.state.first { it.library.note != null }
        assertTrue(s.library.note!!.text.startsWith("Editing machine not reachable · last listed"))
        assertEquals(listOf("a.mp4"), s.library.groups.flatMap { it.items }.map { it.name })
    }

    @Test fun neverListedAndUnreachableNotesNotReachable() = runTest {
        configureUnreachable(); settings.setCurrentProject(name("ep3"))
        item(1, "a.mp4")
        controller.refresh()
        val s = controller.state.first { it.library.note != null }
        assertEquals(graph.statusCopy.notReachable(null), s.library.note)
        assertEquals(listOf("a.mp4"), s.library.groups.flatMap { it.items }.map { it.name })
    }

    @Test fun projectSwitchDropsPreviousListing() = runTest {
        val sv = server(); configure(sv); settings.setCurrentProject(name("ep3"))
        val dir = folder(sv, "ep3"); Files.createDirectories(dir)
        Files.write(dir.resolve("b.mp4"), ByteArray(10))
        controller.refresh()
        rowNamed("b.mp4")
        settings.setCurrentProject(name("other"))
        val s = controller.state.first { it.projectLabel == "other" }
        assertTrue(s.library.groups.flatMap { it.items }.isEmpty())
        assertNull(s.library.note)
    }

    // state text

    @Test fun stateTextComesFromStatusCopy() = runTest {
        settings.setCurrentProject(name("ep3"))
        val states = collecting(controller.state)
        val s = states.awaitLast { it.projectLabel == "ep3" }
        val view = graph.status.view.first()
        assertEquals(graph.statusCopy.projectLabel(view), s.projectLabel)
        assertEquals(graph.statusCopy.statusColumn(view), s.column)
        assertEquals("PROJECT", s.projectHeading)
        assertEquals(graph.statusCopy.pill(view), s.pill)
    }

    // delete from phone

    private suspend fun doneOnServer(sv: TestSshServer, vararg files: Pair<String, Int>, remoteSize: (String) -> Int = { n -> files.first { it.first == n }.second }) {
        settings.setCurrentProject(name("ep3")); configure(sv)
        val dir = folder(sv, "ep3"); Files.createDirectories(dir)
        files.forEachIndexed { i, (n, size) ->
            Files.write(dir.resolve(n), ByteArray(remoteSize(n)))
            item(i + 1L, n, ItemState.DONE, size = size.toLong())
        }
    }

    @Test fun freeUpSpaceUnreachableChangesNothing() = runTest {
        settings.setCurrentProject(name("ep3")); configureUnreachable()
        item(1, "a.mp4", ItemState.DONE)
        controller.freeUpSpace()
        val s = controller.state.first { it.notice != null }
        assertEquals(MainCopy.NOT_REACHABLE, s.notice)
        assertNull(s.phonePrompt); assertNull(s.phoneDelete)
        assertFalse(dao.byId(1)!!.phoneDeleted)
    }

    @Test fun freeUpSpaceWithNothingVerifiedSaysSo() = runTest {
        doneOnServer(server(), "a.mp4" to 100, remoteSize = { 99 })
        controller.freeUpSpace()
        assertEquals(MainCopy.NOTHING_TO_FREE, controller.state.first { it.notice != null }.notice)
    }

    @Test fun freeUpSpacePromptsForVerifiedClipsOnly() = runTest {
        doneOnServer(server(), "a.mp4" to 100, "b.mp4" to 50, remoteSize = { n -> if (n == "a.mp4") 100 else 49 })
        item(3, "c.mp4", ItemState.QUEUED)
        controller.freeUpSpace()
        val s = controller.state.first { it.phonePrompt != null }
        val f = graph.formatters
        assertEquals("Delete 1 clip (${f.size(100)}) from this phone? It stays on the editing machine.", s.phonePrompt!!.text)
        assertEquals(PhoneDeleteRequest(listOf(1L), listOf("content://media/1")), s.phonePrompt!!.request)
        assertNull(s.phoneDelete)
    }

    @Test fun confirmingFreeUpSpaceHandsTheRequestOverOnce() = runTest {
        doneOnServer(server(), "a.mp4" to 100)
        controller.freeUpSpace()
        controller.state.first { it.phonePrompt != null }
        controller.confirmPhonePrompt()
        val s = controller.state.first { it.phoneDelete != null }
        assertNull(s.phonePrompt)
        assertEquals(listOf(1L), s.phoneDelete!!.itemIds)
        controller.phoneDeleteLaunched()
        assertNull(controller.state.first().phoneDelete)
        assertFalse(dao.byId(1)!!.phoneDeleted)
    }

    @Test fun cancellingFreeUpSpaceDeletesNothing() = runTest {
        doneOnServer(server(), "a.mp4" to 100)
        controller.freeUpSpace()
        controller.state.first { it.phonePrompt != null }
        controller.cancelPhonePrompt()
        val s = controller.state.first()
        assertNull(s.phonePrompt); assertNull(s.phoneDelete)
    }

    @Test fun deleteFromPhoneRequestsVerifiedClip() = runTest {
        doneOnServer(server(), "a.mp4" to 100)
        controller.refresh()
        val row = controller.state.first { st -> st.library.groups.flatMap { it.items }.any { RowAction.DELETE_PHONE in it.actions } }
            .library.groups.flatMap { it.items }.first { it.name == "a.mp4" }
        controller.onAction(row, RowAction.DELETE_PHONE)
        assertEquals(listOf(1L), controller.state.first { it.phoneDelete != null }.phoneDelete!!.itemIds)
    }

    @Test fun deleteFromPhoneRechecksTheEditingMachine() = runTest {
        val sv = server()
        doneOnServer(sv, "a.mp4" to 100)
        controller.refresh()
        val row = controller.state.first { st -> st.library.groups.flatMap { it.items }.any { RowAction.DELETE_PHONE in it.actions } }
            .library.groups.flatMap { it.items }.first { it.name == "a.mp4" }
        Files.delete(folder(sv, "ep3").resolve("a.mp4"))
        controller.onAction(row, RowAction.DELETE_PHONE)
        val s = controller.state.first { it.notice != null }
        assertEquals(MainCopy.notOnMachine("a.mp4"), s.notice)
        assertNull(s.phoneDelete)
    }

    @Test fun phoneDeletedKeepsTheClipAsOnEditingMachine() = runTest {
        doneOnServer(server(), "a.mp4" to 100)
        controller.phoneDeleted(listOf(1L))
        assertTrue(dao.byId(1)!!.phoneDeleted)
        controller.refresh()
        val row = controller.state.first { st -> st.library.groups.flatMap { it.items }.any { it.phoneDeleted } }
            .library.groups.flatMap { it.items }.single()
        assertEquals(1L, row.itemId)
        assertEquals(listOf(RowAction.DELETE_REMOTE), row.actions)
        assertEquals(1, graph.status.status.first { it.projectClipCount == 1 }.projectClipCount)
    }

    @Test fun refreshMarksUploadedClipsDeletedOutsideTheApp() = runTest {
        doneOnServer(server(), "a.mp4" to 100, "b.mp4" to 200)
        goneIds += 2L
        controller.refresh()
        assertFalse(dao.byId(1)!!.phoneDeleted)
        assertTrue(dao.byId(2)!!.phoneDeleted)
        val row = controller.state.first { st -> st.library.groups.flatMap { it.items }.any { it.phoneDeleted } }
            .library.groups.flatMap { it.items }.single { it.phoneDeleted }
        assertEquals("b.mp4", row.name)
    }

    @Test fun deletingTheLastCopyRemovesFileAndClip() = runTest {
        val sv = server()
        doneOnServer(sv, "a.mp4" to 100)
        controller.phoneDeleted(listOf(1L))
        controller.refresh()
        val row = controller.state.first { st -> st.library.groups.flatMap { it.items }.any { it.phoneDeleted } }
            .library.groups.flatMap { it.items }.single()
        controller.onAction(row, RowAction.DELETE_REMOTE)
        assertEquals(MainCopy.deleteLastCopyQuestion("a.mp4"), controller.state.first { it.deletePrompt != null }.deletePrompt!!.text)
        controller.confirmDelete()
        assertFalse(Files.exists(folder(sv, "ep3").resolve("a.mp4")))
        assertNull(dao.byId(1))
    }

    // copy and source

    @Test fun freeQuestionText() =
        assertEquals("Delete 3 clips (1 GB) from this phone? They stay on the editing machine.", MainCopy.freeQuestion(3, "3 clips", "1 GB"))

    @Test fun deleteQuestionText() = assertEquals("Delete a.mp4 from the editing machine?", MainCopy.deleteQuestion("a.mp4"))

    @Test fun actionLabels() {
        assertEquals("Untag", MainCopy.label(RowAction.UNTAG))
        assertEquals("Retry", MainCopy.label(RowAction.RETRY))
        assertEquals("Delete from editing machine", MainCopy.label(RowAction.DELETE_REMOTE))
        assertEquals("Delete from phone", MainCopy.label(RowAction.DELETE_PHONE))
    }

    @Test fun mainScreenSourcesNeverMergeOrFilterListings() {
        val files = SourceScan.mainKotlinFiles().filter { it.name in setOf("MainController.kt", "MainScreen.kt", "MainActivity.kt") }
        assertTrue(files.isNotEmpty())
        files.forEach { f ->
            val code = SourceScan.codeOnly(f.readText())
            listOf("RemotePaths", ".displayName", "isPart").forEach { assertFalse("${f.name} contains $it", code.contains(it)) }
        }
    }
}
