package dev.clipsync.picker

import dev.clipsync.commands.Commands
import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.testing.awaitLast
import dev.clipsync.testing.collecting
import java.io.Closeable
import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PickerControllerTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(5_000_000L)
    private val upload = FakeUploadScheduler()
    private val graph by lazy { TestAppGraph(stores, clock = clock, uploadScheduler = upload) }
    private val closeables = mutableListOf<Closeable>()
    private val settings get() = stores.settingsRepository

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private val commands by lazy {
        Commands(
            graph.modeController, FakeModeScheduler(), upload, graph.untag, settings, graph.status,
            { null }, stores.sessionDao, stores.taggedItemDao, clock,
        )
    }
    private val controller by lazy { PickerController.from(graph, commands) }

    private fun server() = TestSshServer("alice", graph.identity.publicKeyLine()).also { closeables.add(it) }
    private fun name(s: String) = ProjectName.parse(s)!!
    private fun root(s: TestSshServer) = s.homePath().resolve("Videos/YouTube")

    private suspend fun configure(s: TestSshServer, trusted: String? = s.fingerprint) {
        settings.setUsername("alice"); settings.setPort(s.port)
        settings.setAddresses(listOf(Address("lan", s.host)))
        settings.setTrustedHostKeyFingerprint(trusted)
    }

    private suspend fun configureUnreachable() {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
    }

    private suspend fun seed(vararg names: Pair<String, Long>) =
        names.forEach { (n, at) -> stores.projectCacheDao.upsert(ProjectCacheEntry(n, 3, at, at, false)) }

    @Test fun openShowsSeededCacheMostRecentFirstBeforeRefresh() = runTest {
        seed("old" to 1_000L, "new" to 2_000L)
        val states = collecting(controller.state)
        val s = states.awaitLast { it.rows.size == 2 }
        assertEquals(listOf("new", "old"), s.rows.map { it.name.value })
        assertFalse(s.offline)
    }

    @Test fun refreshReplacesRowsWithServerFolders() = runTest {
        val sv = server(); configure(sv)
        Files.createDirectories(root(sv).resolve("ep1")); Files.createDirectories(root(sv).resolve("ep2"))
        seed("gone" to 1_000L)
        val states = collecting(controller.state)
        controller.refresh()
        val s = states.awaitLast { r -> r.rows.map { it.name.value }.toSet() == setOf("ep1", "ep2") }
        assertFalse(s.offline)
    }

    @Test fun refreshWithNoRouteKeepsCacheAndSetsOffline() = runTest {
        configureUnreachable(); seed("a" to 1_000L, "b" to 2_000L)
        val states = collecting(controller.state)
        controller.refresh()
        val s = states.awaitLast { it.offline }
        assertEquals(listOf("b", "a"), s.rows.map { it.name.value })
    }

    @Test fun refreshOnHostKeyChangedKeepsCacheAndSetsOffline() = runTest {
        val sv = server(); configure(sv, trusted = "SHA256:other"); seed("a" to 1_000L)
        val states = collecting(controller.state)
        controller.refresh()
        val s = states.awaitLast { it.offline }
        assertEquals(listOf("a"), s.rows.map { it.name.value })
    }

    @Test fun checkMarkFollowsCurrentProject() = runTest {
        seed("ep1" to 2_000L, "ep2" to 1_000L)
        settings.setCurrentProject(name("ep1"))
        val states = collecting(controller.state)
        val s = states.awaitLast { it.rows.size == 2 && it.rows.any { r -> r.selected } }
        assertEquals(listOf("ep1"), s.rows.filter { it.selected }.map { it.name.value })
    }

    @Test fun setFieldTextUpdatesState() = runTest {
        val states = collecting(controller.state)
        controller.setFieldText("desk-tour")
        val s = states.awaitLast { it.fieldText == "desk-tour" }
        assertTrue(s.canCreate)
    }

    @Test fun finishedStartsFalse() = assertFalse(controller.finished.value)

    @Test fun createWithServerUpMakesFolderUpsertsAndSwitches() = runTest {
        val sv = server(); configure(sv)
        controller.create(name("desk-tour"))
        assertTrue(Files.isDirectory(root(sv).resolve("desk-tour")))
        val now = clock.now()
        val e = stores.projectCacheDao.all().first().single { it.name == "desk-tour" }
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, false), e)
        assertEquals("desk-tour", settings.current().currentProject?.value)
        assertTrue(controller.finished.value)
    }

    @Test fun createWithNoRouteUpsertsPendingAndStillSwitches() = runTest {
        configureUnreachable()
        controller.create(name("desk-tour"))
        val now = clock.now()
        val e = stores.projectCacheDao.all().first().single { it.name == "desk-tour" }
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, true), e)
        assertEquals("desk-tour", settings.current().currentProject?.value)
        assertTrue(controller.finished.value)
    }

    @Test fun pickSwitchesWithoutRemoteCall() = runTest {
        val sv = server(); configure(sv)
        controller.pick(name("ep2"))
        assertEquals("ep2", settings.current().currentProject?.value)
        assertTrue(controller.finished.value)
        assertEquals(0, sv.sessionsOpened)
    }

    @Test fun createCompletesWhenCallerCancelled() = runTest {
        configureUnreachable()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { controller.create(name("desk-tour")) }
        job.cancel()
        job.join()
        val now = clock.now()
        val e = stores.projectCacheDao.all().first().singleOrNull { it.name == "desk-tour" }
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, true), e)
        assertEquals("desk-tour", settings.current().currentProject?.value)
        assertTrue(controller.finished.value)
    }

    @Test fun pickCompletesWhenCallerCancelled() = runTest {
        val job = launch(start = CoroutineStart.UNDISPATCHED) { controller.pick(name("ep2")) }
        job.cancel()
        job.join()
        assertEquals("ep2", settings.current().currentProject?.value)
        assertTrue(controller.finished.value)
    }
}
