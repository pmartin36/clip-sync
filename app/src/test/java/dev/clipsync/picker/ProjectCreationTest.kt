package dev.clipsync.picker

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val CREATE_ALLOWED = Regex("""^src/[^/]+/java/dev/clipsync/(picker/ProjectCreation\.kt|sftp/|data/db/)""")
private val CREATE_SITES = Regex("""\.createProject\(|\bProjectCacheEntry\(""")

/** One message per remote project create or cache-entry construction outside the allowed owners. */
fun projectCreationViolations(source: String, relPath: String): List<String> {
    if (CREATE_ALLOWED.containsMatchIn(relPath)) return emptyList()
    return SourceScan.codeOnly(source).lines().flatMapIndexed { i, line ->
        CREATE_SITES.findAll(line).map { "$relPath:${i + 1}: ${it.value}" }.toList()
    }
}

@RunWith(RobolectricTestRunner::class)
class ProjectCreationTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(5_000_000L)
    private val graph by lazy { TestAppGraph(stores, clock = clock) }
    private val closeables = mutableListOf<Closeable>()
    private val settings get() = stores.settingsRepository
    private val creation by lazy { ProjectCreation.from(graph) }

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private fun name(s: String) = ProjectName.parse(s)!!
    private suspend fun entries() = stores.projectCacheDao.all().first()

    @Test fun serverUpCreatesFolderAndUpsertsNonPendingEntry() = runTest {
        val sv = TestSshServer("alice", graph.identity.publicKeyLine()).also { closeables.add(it) }
        settings.setUsername("alice"); settings.setPort(sv.port)
        settings.setAddresses(listOf(Address("lan", sv.host)))
        settings.setTrustedHostKeyFingerprint(sv.fingerprint)
        settings.setCurrentProject(name("ep1"))
        creation.create(name("desk-tour"))
        assertTrue(Files.isDirectory(sv.homePath().resolve("Videos/YouTube/desk-tour")))
        val now = clock.now()
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, false), entries().single { it.name == "desk-tour" })
    }

    @Test fun noRouteUpsertsPendingEntry() = runTest {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
        creation.create(name("desk-tour"))
        val now = clock.now()
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, true), entries().single { it.name == "desk-tour" })
    }

    @Test fun createLeavesCurrentProjectUnchanged() = runTest {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
        settings.setCurrentProject(name("ep1"))
        creation.create(name("desk-tour"))
        assertEquals("ep1", settings.current().currentProject?.value)
    }

    @Test fun completesWhenCallerCancelled() = runTest {
        settings.setUsername("alice"); settings.setPort(1)
        settings.setAddresses(listOf(Address("dead", "127.0.0.3")))
        settings.setTrustedHostKeyFingerprint("SHA256:x")
        val job = launch(start = CoroutineStart.UNDISPATCHED) { creation.create(name("desk-tour")) }
        job.cancel(); job.join()
        val now = clock.now()
        assertEquals(ProjectCacheEntry("desk-tour", 0, now, now, true), entries().singleOrNull { it.name == "desk-tour" })
    }

    private fun path(rel: String) = "src/main/java/dev/clipsync/$rel"
    private fun fails(code: String, rel: String) = assertTrue(code, projectCreationViolations(code, path(rel)).isNotEmpty())
    private fun passes(code: String, rel: String) = assertEquals(code, emptyList<String>(), projectCreationViolations(code, path(rel)))

    @Test fun createCallFailsInUiAndGallery() {
        fails("remoteOps.createProject(n)", "ui/X.kt")
        fails("remoteOps.createProject(n)", "gallery/X.kt")
    }
    @Test fun cacheEntryConstructionFailsInPickerController() =
        fails("ProjectCacheEntry(n, 0, t, t, true)", "picker/PickerController.kt")
    @Test fun ownersPass() {
        passes("remoteOps.createProject(n)\nProjectCacheEntry(n, 0, t, t, true)", "picker/ProjectCreation.kt")
        passes("ProjectCacheEntry(n, 0, t, t, false)", "sftp/RemoteFs.kt")
        passes("class ProjectCacheEntry(val a: Int)\nProjectCacheEntry(1)", "data/db/Entities.kt")
    }
    @Test fun commentsPass() = passes("// remoteOps.createProject(n)\n/* ProjectCacheEntry(n) */", "gallery/X.kt")
    @Test fun debugSourceSetIsScanned() =
        assertTrue(projectCreationViolations("x.createProject(n)", "src/debug/java/dev/clipsync/ui/X.kt").isNotEmpty())

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { projectCreationViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
