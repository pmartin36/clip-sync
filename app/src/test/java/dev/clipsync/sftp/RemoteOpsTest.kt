package dev.clipsync.sftp

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.RemoteSession
import dev.clipsync.ssh.Router
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.schmizz.sshj.SSHClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteOpsTest {
    @get:Rule val stores = TestStores()
    private val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
    private val closeables = mutableListOf<Closeable>()
    private val clock = FakeClock(5_000L)

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private val settings get() = stores.settingsRepository
    private val status by lazy {
        StatusRepository(stores.statusStore, stores.sessionDao, stores.taggedItemDao, settings, FakeSyncStateSource())
    }
    private val ops by lazy { RemoteOps(Router(settings, AddressConnector(identity)), settings, stores.projectCacheDao, status, clock) }

    private fun server() = TestSshServer("alice", identity.publicKeyLine()).also { closeables.add(it) }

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

    private suspend fun seedStatus() {
        status.setBlocked(BlockedReason.NO_ROUTE)
        status.setRetryStreak(4)
        status.markGaveUp()
        status.markNoRouteSince(1234)
    }

    private suspend fun assertStatusUntouched() {
        val s = status.status.first()
        assertEquals(BlockedReason.NO_ROUTE, s.blockedReason)
        assertTrue(s.gaveUp)
        assertEquals(4, status.retryStreak())
        assertEquals(1234L, status.noRouteSince())
    }

    private suspend fun lastConnection() = status.status.first().lastConnection

    private fun projectsRoot(s: TestSshServer) = s.homePath().resolve("Videos/YouTube")

    private fun isClosed(fs: RemoteFs): Boolean {
        val session = RemoteFs::class.java.getDeclaredField("session").apply { isAccessible = true }.get(fs) as RemoteSession
        val client = RemoteSession::class.java.getDeclaredField("client").apply { isAccessible = true }.get(session) as SSHClient
        return !client.isConnected
    }

    @Test fun listProjectsReturnsFoldersRouteAndReplacesCache() = runTest {
        val s = server(); configure(s); seedStatus()
        Files.createDirectories(projectsRoot(s).resolve("ep1"))
        Files.createDirectories(projectsRoot(s).resolve("ep2"))
        stores.projectCacheDao.upsert(ProjectCacheEntry("stale", 0, 0, 0, false))
        val r = ops.listProjects()
        assertTrue(r.toString(), r is RemoteResult.Ok)
        r as RemoteResult.Ok
        assertEquals(setOf("ep1", "ep2"), r.value.map { it.name }.toSet())
        assertEquals("lan", r.route)
        assertEquals(setOf("ep1", "ep2"), stores.projectCacheDao.all().first().map { it.name }.toSet())
    }

    @Test fun okSetsConnectedWithRoute() = runTest {
        val s = server(); configure(s); seedStatus()
        ops.listProjects()
        assertEquals(ConnectionResult.Connected("lan"), lastConnection())
    }

    @Test fun okLeavesBlockedStreakAndGiveUpUntouched() = runTest {
        val s = server(); configure(s); seedStatus()
        ops.listProjects()
        assertStatusUntouched()
    }

    @Test fun createProjectMakesFolder() = runTest {
        val s = server(); configure(s)
        val r = ops.createProject(ProjectName.parse("newep")!!)
        assertTrue(r.toString(), r is RemoteResult.Ok)
        assertTrue(Files.isDirectory(projectsRoot(s).resolve("newep")))
    }

    @Test fun listFilesReturnsPlacedFile() = runTest {
        val s = server(); configure(s)
        Files.createDirectories(projectsRoot(s).resolve("ep1"))
        Files.write(projectsRoot(s).resolve("ep1/a.mp4"), ByteArray(3))
        val r = ops.listFiles("ep1")
        assertTrue(r.toString(), r is RemoteResult.Ok)
        assertEquals(listOf("a.mp4"), (r as RemoteResult.Ok).value.map { it.name })
    }

    @Test fun deleteFileRemovesFromDisk() = runTest {
        val s = server(); configure(s)
        Files.createDirectories(projectsRoot(s).resolve("ep1"))
        val f = projectsRoot(s).resolve("ep1/a.mp4")
        Files.write(f, ByteArray(3))
        val r = ops.deleteFile("ep1", "a.mp4")
        assertTrue(r.toString(), r is RemoteResult.Ok)
        assertFalse(Files.exists(f))
    }

    @Test fun noRouteFromEveryOperation() = runTest {
        configureUnreachable(); seedStatus()
        assertEquals(RemoteResult.NoRoute, ops.listProjects())
        assertEquals(RemoteResult.NoRoute, ops.createProject(ProjectName.parse("x")!!))
        assertEquals(RemoteResult.NoRoute, ops.listFiles("x"))
        assertEquals(RemoteResult.NoRoute, ops.deleteFile("x", "f"))
    }

    @Test fun noRouteSetsConnectionFailed() = runTest {
        configureUnreachable(); seedStatus()
        status.setConnection(ConnectionResult.Connected("x"))
        ops.listProjects()
        assertEquals(ConnectionResult.Failed, lastConnection())
    }

    @Test fun noRouteLeavesBlockedStreakAndGiveUpUntouched() = runTest {
        configureUnreachable(); seedStatus()
        ops.listProjects()
        assertStatusUntouched()
    }

    @Test fun hostKeyChangedResultAndConnectionUnchanged() = runTest {
        val s = server(); configure(s, trusted = "SHA256:other"); seedStatus()
        status.setConnection(ConnectionResult.Connected("seeded"))
        assertEquals(RemoteResult.HostKeyChanged, ops.listProjects())
        assertEquals(ConnectionResult.Connected("seeded"), lastConnection())
        assertStatusUntouched()
    }

    @Test fun thrownBlockBecomesFailedWithMessage() = runTest {
        val s = server(); configure(s); seedStatus()
        status.setConnection(ConnectionResult.Connected("seeded"))
        val r = ops.withRemote<Unit> { throw IOException("boom") }
        assertEquals(RemoteResult.Failed("boom"), r)
        assertEquals(ConnectionResult.Connected("seeded"), lastConnection())
        assertStatusUntouched()
    }

    @Test fun sessionClosedAfterOk() = runTest {
        val s = server(); configure(s)
        var seen: RemoteFs? = null
        ops.withRemote { seen = it }
        assertTrue(isClosed(seen!!))
    }

    @Test fun sessionClosedAfterThrow() = runTest {
        val s = server(); configure(s)
        var seen: RemoteFs? = null
        ops.withRemote<Unit> { seen = it; throw IOException("boom") }
        assertTrue(isClosed(seen!!))
    }

    @Test fun cancellationIsRethrownAndSessionClosed() = runTest {
        val s = server(); configure(s)
        var seen: RemoteFs? = null
        try {
            ops.withRemote<Unit> { seen = it; throw CancellationException("stop") }
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
        assertTrue(isClosed(seen!!))
    }

    @Test fun firstUseFingerprintIsPersistedThroughRouter() = runTest {
        val s = server(); configure(s, trusted = null)
        ops.listProjects()
        assertEquals(s.fingerprint, settings.current().trustedHostKeyFingerprint)
    }
}
