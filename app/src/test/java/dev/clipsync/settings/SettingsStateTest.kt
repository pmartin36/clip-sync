package dev.clipsync.settings

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.Settings
import dev.clipsync.sftp.AddressProbe
import dev.clipsync.sftp.KeyMatch
import dev.clipsync.sftp.ProbeResult
import dev.clipsync.status.ColorToken.DANGER
import dev.clipsync.status.ColorToken.MUTED
import dev.clipsync.status.ColorToken.SUCCESS
import dev.clipsync.status.StatusCopy
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.format.Formatters
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStateTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(1_000_000_000L)
    private val formatters = Formatters(clock, ZoneId.of("Europe/Berlin"))
    private val copy = StatusCopy(formatters)
    private val repo get() = stores.settingsRepository

    private fun state(
        username: String = "alice", folder: String = "~/Videos/YouTube", primary: String = "a", backup: String = "",
        port: String = "22", fingerprint: String? = null, delay: AutoOffDelay = AutoOffDelay.HOUR_2,
    ) = SettingsState(username, folder, primary, backup, port, fingerprint, delay)

    private suspend fun seedStored() {
        repo.setUsername("old"); repo.setProjectsFolder("~/old"); repo.setPort(2200)
        repo.setAddresses(listOf(Address("Primary", "a")))
    }

    // validation

    @Test fun portZeroInvalid() = runTest {
        seedStored()
        val s = state(port = "0")
        assertEquals("Port must be 1 to 65535", s.portError)
        assertFalse(s.save(SettingsField.PORT, repo))
        assertEquals(2200, repo.current().port)
    }

    @Test fun port65536Invalid() = runTest {
        seedStored()
        val s = state(port = "65536")
        assertEquals("Port must be 1 to 65535", s.portError)
        assertFalse(s.save(SettingsField.PORT, repo))
        assertEquals(2200, repo.current().port)
    }

    @Test fun portTextInvalid() = runTest {
        seedStored()
        val s = state(port = "abc")
        assertEquals("Port must be 1 to 65535", s.portError)
        assertFalse(s.save(SettingsField.PORT, repo))
        assertEquals(2200, repo.current().port)
    }

    @Test fun port2222Saved() = runTest {
        val s = state(port = "2222")
        assertNull(s.portError)
        assertTrue(s.save(SettingsField.PORT, repo))
        assertEquals(2222, repo.current().port)
    }

    @Test fun blankPrimaryRejected() = runTest {
        seedStored()
        val s = state(primary = "", backup = "b")
        assertEquals("IP / hostname is required", s.primaryError)
        assertFalse(s.save(SettingsField.PRIMARY, repo))
        assertFalse(s.save(SettingsField.BACKUP, repo))
        assertEquals(listOf(Address("Primary", "a")), repo.current().addresses)
    }

    @Test fun whitespacePrimaryRejected() = runTest {
        seedStored()
        val s = state(primary = "   ")
        assertEquals("IP / hostname is required", s.primaryError)
        assertFalse(s.save(SettingsField.PRIMARY, repo))
        assertEquals(listOf(Address("Primary", "a")), repo.current().addresses)
    }

    // addresses

    @Test fun blankBackupStoresPrimaryOnly() = runTest {
        assertTrue(state(primary = "h", backup = "").save(SettingsField.PRIMARY, repo))
        assertEquals(listOf(Address("Primary", "h")), repo.current().addresses)
    }

    @Test fun whitespaceBackupStoresPrimaryOnly() = runTest {
        assertTrue(state(primary = "h", backup = "  ").save(SettingsField.BACKUP, repo))
        assertEquals(listOf(Address("Primary", "h")), repo.current().addresses)
    }

    @Test fun filledBackupStoresBoth() = runTest {
        assertTrue(state(primary = "h", backup = "g").save(SettingsField.BACKUP, repo))
        assertEquals(listOf(Address("Primary", "h"), Address("Backup", "g")), repo.current().addresses)
    }

    @Test fun storedAddressesLoadByPosition() {
        val s = SettingsState.from(Settings(addresses = listOf(Address("Primary", "a"), Address("Backup", "b"))))
        assertEquals("a", s.primary)
        assertEquals("b", s.backup)
    }

    @Test fun noStoredAddressesLoadBlank() {
        val s = SettingsState.from(Settings(addresses = emptyList()))
        assertEquals("", s.primary)
        assertEquals("", s.backup)
    }

    @Test fun loadMapsOtherFields() {
        val s = SettingsState.from(Settings(username = "u", projectsFolder = "~/p", port = 2222, autoOffDelay = AutoOffDelay.NEVER,
            trustedHostKeyFingerprint = "SHA256:x"))
        assertEquals("u", s.username)
        assertEquals("~/p", s.projectsFolder)
        assertEquals("2222", s.port)
        assertEquals(AutoOffDelay.NEVER, s.autoOffDelay)
        assertEquals("SHA256:x", s.trustedFingerprint)
    }

    // mapping

    @Test fun saveUsernameWritesOnlyUsername() = runTest {
        seedStored()
        assertTrue(state(username = "bob", folder = "~/other", port = "1").save(SettingsField.USERNAME, repo))
        val c = repo.current()
        assertEquals("bob", c.username)
        assertEquals("~/old", c.projectsFolder)
        assertEquals(2200, c.port)
    }

    @Test fun saveProjectsFolderWritesFolder() = runTest {
        seedStored()
        assertTrue(state(folder = "~/Clips").save(SettingsField.PROJECTS_FOLDER, repo))
        val c = repo.current()
        assertEquals("~/Clips", c.projectsFolder)
        assertEquals("old", c.username)
    }

    @Test fun saveAllWritesEveryValidField() = runTest {
        assertTrue(state(username = "bob", folder = "~/Clips", primary = "h", backup = "g", port = "2222").saveAll(repo))
        val c = repo.current()
        assertEquals("bob", c.username)
        assertEquals("~/Clips", c.projectsFolder)
        assertEquals(2222, c.port)
        assertEquals(listOf(Address("Primary", "h"), Address("Backup", "g")), c.addresses)
    }

    @Test fun saveAllSkipsInvalidPortButWritesRest() = runTest {
        seedStored()
        assertFalse(state(username = "bob", port = "0").saveAll(repo))
        val c = repo.current()
        assertEquals("bob", c.username)
        assertEquals(2200, c.port)
    }

    // keys

    @Test fun noFingerprint() {
        val s = state(fingerprint = null)
        assertEquals("None yet", s.trustedKeyText)
        assertFalse(s.canForget)
    }

    @Test fun trustedFingerprint() {
        val s = state(fingerprint = "SHA256:x")
        assertEquals("SHA256:x", s.trustedKeyText)
        assertTrue(s.canForget)
    }

    // auto-off

    @Test fun autoOffLabels() {
        val expected = mapOf(
            AutoOffDelay.MIN_30 to "30 minutes", AutoOffDelay.HOUR_1 to "1 hour", AutoOffDelay.HOUR_2 to "2 hours",
            AutoOffDelay.HOUR_4 to "4 hours", AutoOffDelay.NEVER to "Never",
        )
        assertEquals(AutoOffDelay.values().toSet(), expected.keys)
        for ((d, label) in expected) {
            assertEquals(label, SettingsState.autoOffLabel(d))
            assertEquals(label, state(delay = d).autoOffLabel)
            assertEquals(d, SettingsState.autoOffDelay(label))
        }
    }

    @Test fun autoOffOptionOrder() = assertEquals(
        listOf(AutoOffDelay.MIN_30, AutoOffDelay.HOUR_1, AutoOffDelay.HOUR_2, AutoOffDelay.HOUR_4, AutoOffDelay.NEVER),
        SettingsState.AUTO_OFF_OPTIONS,
    )

    @Test fun autoOffUnknownLabel() = assertNull(SettingsState.autoOffDelay("3 hours"))

    // probe rows

    private fun addr(
        label: String, reachable: Boolean = true, ms: Long? = 14, match: KeyMatch = KeyMatch.MATCH, auth: Boolean = true,
    ) = AddressProbe(label, "h", reachable, ms, match, null, auth, null)

    private fun rows(vararg a: AddressProbe, writable: Boolean = true, count: Int? = 7) =
        SettingsState.probeRows(ProbeResult(a.toList(), writable, count), copy, formatters)

    @Test fun reachableRow() =
        assertEquals(ProbeRow("Primary", "14 ms", SUCCESS, MUTED), rows(addr("Primary")).first())

    @Test fun unreachableRow() =
        assertEquals(ProbeRow("Backup", "Not reachable", DANGER, DANGER), rows(addr("Backup", reachable = false, ms = null)).first())

    @Test fun mismatchRow() {
        val row = rows(addr("Primary", match = KeyMatch.MISMATCH, auth = false)).first()
        assertEquals("Host key changed", row.detail)
        assertEquals(DANGER, row.detailColor)
        assertEquals(DANGER, row.mark)
    }

    @Test fun authFailedRow() {
        val row = rows(addr("Primary", auth = false)).first()
        assertEquals("Key not accepted", row.detail)
        assertEquals(DANGER, row.detailColor)
        assertEquals(DANGER, row.mark)
    }

    @Test fun folderWritableWithCount() =
        assertEquals(ProbeRow("Projects folder writable", "7 projects", SUCCESS, MUTED), rows(addr("Primary")).last())

    @Test fun folderWritableWithoutCount() =
        assertEquals(ProbeRow("Projects folder writable", null, SUCCESS, MUTED), rows(addr("Primary"), count = null).last())

    @Test fun folderNotWritable() =
        assertEquals(ProbeRow("Projects folder not writable", null, DANGER, DANGER), rows(addr("Primary"), writable = false).last())

    @Test fun rowOrderAddressesThenFolder() =
        assertEquals(listOf("Primary", "Backup", "Projects folder writable"), rows(addr("Primary"), addr("Backup")).map { it.label })

    // header

    @Test fun headerJustNow() = assertEquals("Last test · just now", SettingsState.lastTestHeader(clock.now(), formatters))

    @Test fun headerFiveMinutes() {
        val tested = clock.now()
        clock.advanceBy(5 * 60_000)
        assertEquals("Last test · 5 min ago", SettingsState.lastTestHeader(tested, formatters))
    }
}
