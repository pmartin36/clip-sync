package dev.clipsync.sftp

import dev.clipsync.core.Clock
import dev.clipsync.data.Address
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConnectionProbeTest {
    @get:Rule val stores = TestStores()
    private val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
    private val closeables = mutableListOf<Closeable>()

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private fun server(host: String = "127.0.0.1", port: Int = 0, hostKey: java.security.KeyPair = TestSshServer.newHostKey()) =
        TestSshServer("alice", identity.publicKeyLine(), host, port, hostKey).also { closeables.add(it) }

    private suspend fun configure(port: Int, vararg addrs: Pair<String, String>, user: String = "alice", trusted: String? = null) {
        val s = stores.settingsRepository
        s.setUsername(user); s.setPort(port)
        s.setAddresses(addrs.map { Address(it.first, it.second) })
        s.setTrustedHostKeyFingerprint(trusted)
    }

    private fun steppingClock(vararg values: Long): Clock {
        val it = values.iterator()
        var last = values.last()
        return object : Clock { override fun now(): Long = if (it.hasNext()) it.next().also { v -> last = v } else last }
    }

    private fun probe(clock: Clock = object : Clock { override fun now() = 0L }) =
        ConnectionProbe(stores.settingsRepository, AddressConnector(identity), stores.projectCacheDao, clock)

    @Test fun unreachableThenReachableReportsEachAddress() = runTest {
        val a = server()
        configure(a.port, "dead" to "127.0.0.3", "lan" to a.host, trusted = a.fingerprint)
        Files.createDirectories(a.homePath().resolve("Videos/YouTube/ep1"))
        Files.createDirectories(a.homePath().resolve("Videos/YouTube/ep2"))
        val r = probe(steppingClock(0, 0, 100, 137)).run()
        val dead = r.addresses[0]
        assertEquals("dead", dead.label)
        assertFalse(dead.reachable)
        assertNull(dead.latencyMs)
        assertEquals(KeyMatch.NOT_CHECKED, dead.keyMatch)
        assertTrue(dead.error != null)
        val lan = r.addresses[1]
        assertTrue(lan.reachable)
        assertTrue(lan.authenticated)
        assertEquals(KeyMatch.MATCH, lan.keyMatch)
        assertEquals(37L, lan.latencyMs)
        assertTrue(r.folderWritable)
        assertEquals(2, r.projectCount)
    }

    @Test fun mismatchedKeyIsReachableButNotAuthenticated() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host, trusted = "SHA256:other")
        val r = probe().run()
        val p = r.addresses.single()
        assertTrue(p.reachable)
        assertEquals(KeyMatch.MISMATCH, p.keyMatch)
        assertEquals(a.fingerprint, p.fingerprint)
        assertFalse(p.authenticated)
        assertFalse(r.folderWritable)
        assertNull(r.projectCount)
    }

    @Test fun noTrustedKeyIsFirstUseAndStoresNothing() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host)
        val r = probe().run()
        assertEquals(KeyMatch.FIRST_USE, r.addresses.single().keyMatch)
        assertNull(stores.settingsRepository.current().trustedHostKeyFingerprint)
    }

    @Test fun wrongUsernameIsAuthFailure() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host, user = "bob", trusted = a.fingerprint)
        val p = probe().run().addresses.single()
        assertTrue(p.reachable)
        assertEquals(KeyMatch.MATCH, p.keyMatch)
        assertFalse(p.authenticated)
        assertTrue(p.error!!.startsWith("auth failed"))
    }

    @Test fun readOnlyFolderIsNotWritableButProjectsCounted() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host, trusted = a.fingerprint)
        val root = a.homePath().resolve("Videos/YouTube")
        Files.createDirectories(root.resolve("ep1"))
        Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("r-xr-xr-x"))
        try {
            val r = probe().run()
            assertFalse(r.folderWritable)
            assertEquals(1, r.projectCount)
        } finally {
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test fun twoAnsweringAddressesReportedInOrder() = runTest {
        val a = server()
        val b = server(host = "127.0.0.2", port = a.port, hostKey = a.hostKey)
        configure(a.port, "one" to a.host, "two" to b.host, trusted = a.fingerprint)
        val r = probe().run()
        assertEquals(listOf("one", "two"), r.addresses.map { it.label })
        assertTrue(r.addresses.all { it.reachable && it.authenticated })
        assertEquals(1, a.sessionsOpened)
    }
}
