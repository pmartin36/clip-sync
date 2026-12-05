package dev.clipsync.ssh

import dev.clipsync.data.Address
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RouterTest {
    @get:Rule val stores = TestStores()
    private val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
    private val closeables = mutableListOf<Closeable>()
    private val logs = mutableListOf<String>()

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private fun <T : Closeable> own(c: T): T { closeables.add(c); return c }

    private fun server(
        user: String = "alice", host: String = "127.0.0.1", port: Int = 0,
        hostKey: java.security.KeyPair = TestSshServer.newHostKey(),
    ) = own(TestSshServer(user, identity.publicKeyLine(), host, port, hostKey))

    private suspend fun configure(port: Int, vararg addrs: Pair<String, String>, user: String = "alice") {
        val s = stores.settingsRepository
        s.setUsername(user); s.setPort(port)
        s.setAddresses(addrs.map { Address(it.first, it.second) })
    }

    private fun router() = Router(stores.settingsRepository, AddressConnector(identity)) { logs.add(it) }

    private suspend fun routeOf(): String =
        (router().connect() as ConnectOutcome.Connected).session.also { it.close() }.route

    @Test fun connectsOnConfiguredPortAndUsernameWithLabelAndHome() = runTest {
        val a = server()
        assertTrue(a.port != 22)
        configure(a.port, "lan" to a.host)
        val session = (router().connect() as ConnectOutcome.Connected).session
        try {
            assertEquals("lan", session.route)
            assertEquals(a.homeDir, session.home)
            session.sftp.ls(session.home)
        } finally { session.close() }
    }

    @Test fun wrongUsernameIsNoRouteAndStoresNoFingerprint() = runTest {
        val a = server(user = "alice")
        configure(a.port, "lan" to a.host, user = "bob")
        assertEquals(ConnectOutcome.NoRoute, router().connect())
        assertNull(stores.settingsRepository.current().trustedHostKeyFingerprint)
    }

    @Test fun firstConnectionStoresFingerprint() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host)
        routeOf()
        val stored = stores.settingsRepository.current().trustedHostKeyFingerprint
        assertEquals(a.fingerprint, stored)
        assertTrue(stored!!.startsWith("SHA256:"))
    }

    @Test fun firstInConfiguredOrderWins() = runTest {
        val a = server()
        val b = server(host = "127.0.0.2", port = a.port, hostKey = a.hostKey)
        stores.settingsRepository.setTrustedHostKeyFingerprint(a.fingerprint)
        configure(a.port, "one" to a.host, "two" to b.host)
        assertEquals("one", routeOf())
        assertEquals(1, a.sessionsOpened)
        assertEquals(0, b.sessionsOpened)
    }

    @Test fun swappingOrderSwapsResult() = runTest {
        val a = server()
        val b = server(host = "127.0.0.2", port = a.port, hostKey = a.hostKey)
        stores.settingsRepository.setTrustedHostKeyFingerprint(a.fingerprint)
        configure(a.port, "two" to b.host, "one" to a.host)
        assertEquals("two", routeOf())
        assertEquals(1, b.sessionsOpened)
        assertEquals(0, a.sessionsOpened)
    }

    @Test fun closedFirstAddressFallsThroughToSecond() = runTest {
        val a = server()
        configure(a.port, "dead" to "127.0.0.3", "live" to a.host)
        assertEquals("live", routeOf())
    }

    @Test fun mismatchingFirstAddressIsSkippedForTrustedSecond() = runTest {
        val good = server()
        val bad = server(host = "127.0.0.2", port = good.port)
        stores.settingsRepository.setTrustedHostKeyFingerprint(good.fingerprint)
        configure(good.port, "bad" to bad.host, "good" to good.host)
        assertEquals("good", routeOf())
        assertEquals(good.fingerprint, stores.settingsRepository.current().trustedHostKeyFingerprint)
    }

    @Test fun singleMismatchIsHostKeyChanged() = runTest {
        val a = server()
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        configure(a.port, "lan" to a.host)
        assertEquals(ConnectOutcome.HostKeyChanged, router().connect())
        assertEquals("SHA256:other", stores.settingsRepository.current().trustedHostKeyFingerprint)
    }

    @Test fun allAnsweringMismatchIsHostKeyChanged() = runTest {
        val a = server()
        val b = server(host = "127.0.0.2", port = a.port)
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        configure(a.port, "a" to a.host, "b" to b.host)
        assertEquals(ConnectOutcome.HostKeyChanged, router().connect())
    }

    @Test fun mismatchPlusClosedPortIsHostKeyChanged() = runTest {
        val a = server()
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        configure(a.port, "dead" to "127.0.0.3", "a" to a.host)
        assertEquals(ConnectOutcome.HostKeyChanged, router().connect())
    }

    @Test fun mismatchPlusAuthFailureIsNoRoute() = runTest {
        val mismatching = server()
        val wrongUser = server(user = "carol", host = "127.0.0.2", port = mismatching.port)
        stores.settingsRepository.setTrustedHostKeyFingerprint(wrongUser.fingerprint)
        configure(mismatching.port, "m" to mismatching.host, "w" to wrongUser.host, user = "alice")
        assertEquals(ConnectOutcome.NoRoute, router().connect())
    }

    @Test fun noAddressesIsNoRoute() = runTest {
        configure(2222)
        assertEquals(ConnectOutcome.NoRoute, router().connect())
    }

    @Test fun allClosedIsNoRoute() = runTest {
        configure(a(), "x" to "127.0.0.3", "y" to "127.0.0.5")
        assertEquals(ConnectOutcome.NoRoute, router().connect())
        assertTrue(logs.any { it.contains("no reachable address") })
    }

    private fun a(): Int = server().port

    @Test fun blackholedAddressGivesUpWithinBound() = runTest {
        val port = server().port
        own(TestSshServer.blackhole("127.0.0.4", port))
        configure(port, "hole" to "127.0.0.4")
        val t0 = System.nanoTime()
        val out = router().connect()
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(ConnectOutcome.NoRoute, out)
        assertTrue("took $ms ms", ms < 2_500)
    }

    @Test fun stalledBannerGivesUpWithinBound() = runTest {
        val port = server().port
        own(TestSshServer.stalled("127.0.0.4", port))
        configure(port, "stall" to "127.0.0.4")
        val t0 = System.nanoTime()
        val out = router().connect()
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(ConnectOutcome.NoRoute, out)
        assertTrue("took $ms ms", ms < 2_500)
    }

    @Test fun mismatchLogUsesTechnicalWording() = runTest {
        val a = server()
        stores.settingsRepository.setTrustedHostKeyFingerprint("SHA256:other")
        configure(a.port, "lan" to a.host)
        router().connect()
        assertTrue(logs.any { it.contains("host key mismatch") })
        assertFalse(logs.any { it.contains("Host key changed") })
    }

    @Test fun closeDisconnectsAndIsIdempotent() = runTest {
        val a = server()
        configure(a.port, "lan" to a.host)
        val session = (router().connect() as ConnectOutcome.Connected).session
        session.close()
        assertThrows(Exception::class.java) { session.sftp.ls(session.home) }
        session.close()
    }
}
