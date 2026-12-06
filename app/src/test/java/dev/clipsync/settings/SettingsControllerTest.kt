package dev.clipsync.settings

import dev.clipsync.commands.Commands
import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.ProjectName
import dev.clipsync.sftp.AddressProbe
import dev.clipsync.sftp.KeyMatch
import dev.clipsync.sftp.ProbeResult
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ColorToken
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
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
class SettingsControllerTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(10_000_000L)
    private val upload = FakeUploadScheduler()
    private val modeScheduler = FakeModeScheduler()
    private val graph by lazy { TestAppGraph(stores, clock = clock, uploadScheduler = upload) }
    private val settings get() = stores.settingsRepository

    private val commands by lazy {
        Commands(
            graph.modeController, modeScheduler, upload, graph.untag, settings, graph.status,
            { null }, stores.sessionDao, stores.taggedItemDao, clock,
        )
    }

    private val result = ProbeResult(
        listOf(AddressProbe("Primary", "h", true, 14L, KeyMatch.MATCH, "SHA256:x", true, null)),
        folderWritable = true, projectCount = 3,
    )

    private fun controller(probe: suspend () -> ProbeResult = { result }) = SettingsController(
        commands, settings, graph.forgetHostKey, clock, probe, graph.statusCopy, graph.formatters,
        { graph.identity.publicKeyLine() },
    )

    private suspend fun seed() {
        settings.setUsername("alice"); settings.setProjectsFolder("Videos/YouTube"); settings.setPort(22)
        settings.setAddresses(listOf(Address("Primary", "a")))
    }

    @Test fun loadExposesStoredValues() = runTest {
        seed(); settings.setAllowMobileData(true); settings.setTagPhotos(true)
        val c = controller(); c.load()
        val v = c.view.first { it != null }!!
        assertEquals(SettingsState.from(settings.current()), v.form)
        assertTrue(v.allowMobileData)
        assertTrue(v.tagPhotos)
        assertEquals(graph.identity.publicKeyLine(), v.keyLine)
        assertNull(v.rows)
    }

    @Test fun focusLostOnUsernameWritesOnlyUsername() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.USERNAME, "bob")
        c.onFieldChanged(SettingsField.PROJECTS_FOLDER, "other")
        c.onFieldFocusLost(SettingsField.USERNAME)
        val s = settings.current()
        assertEquals("bob", s.username)
        assertEquals("Videos/YouTube", s.projectsFolder)
    }

    @Test fun focusLostOnBlankPrimaryShowsErrorAndKeepsAddresses() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.PRIMARY, "  ")
        c.onFieldFocusLost(SettingsField.PRIMARY)
        assertEquals("IP / hostname is required", c.view.first()!!.form.primaryError)
        assertEquals(listOf(Address("Primary", "a")), settings.current().addresses)
    }

    @Test fun focusLostOnInvalidPortKeepsPort() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.PORT, "abc")
        c.onFieldFocusLost(SettingsField.PORT)
        assertEquals(22, settings.current().port)
    }

    @Test fun focusLostOnValidPortWritesPort() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.PORT, "2222")
        c.onFieldFocusLost(SettingsField.PORT)
        assertEquals(2222, settings.current().port)
    }

    @Test fun testConnectionSavesFieldsBeforeProbe() = runTest {
        seed()
        var seen: dev.clipsync.data.Settings? = null
        val c = controller { seen = settings.current(); result }
        c.load()
        c.onFieldChanged(SettingsField.USERNAME, "bob")
        c.onFieldChanged(SettingsField.PORT, "2222")
        c.testConnection()
        assertEquals("bob", seen!!.username)
        assertEquals(2222, seen!!.port)
    }

    @Test fun testingIsTrueWhileProbePendingAndRowsSetAfter() = runTest {
        seed()
        val gate = CompletableDeferred<ProbeResult>()
        val entered = CompletableDeferred<Unit>()
        val c = controller { entered.complete(Unit); gate.await() }
        c.load()
        val job = launch { c.testConnection() }
        entered.await()
        assertTrue(c.testing.value)
        gate.complete(result)
        job.join()
        assertFalse(c.testing.value)
        val rows = c.view.first()!!.rows
        assertEquals(SettingsState.probeRows(result, graph.statusCopy, graph.formatters), rows)
        assertEquals(ProbeRow("Primary", "14 ms", ColorToken.SUCCESS, ColorToken.MUTED), rows!!.first())
    }

    @Test fun testingResetWhenProbeThrows() = runTest {
        seed()
        val c = controller { error("boom") }
        c.load()
        runCatching { c.testConnection() }
        assertFalse(c.testing.value)
    }

    @Test fun secondTestWhilePendingDoesNotProbeAgain() = runTest {
        seed()
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<ProbeResult>()
        val entered = CompletableDeferred<Unit>()
        val c = controller { calls.incrementAndGet(); entered.complete(Unit); gate.await() }
        c.load()
        val first = launch { c.testConnection() }
        entered.await()
        c.testConnection()
        gate.complete(result)
        first.join()
        assertEquals(1, calls.get())
    }

    @Test fun headerFollowsClockAfterTest() = runTest {
        seed(); val c = controller(); c.load()
        assertNull(c.lastTestHeader())
        c.testConnection()
        assertEquals("Last test · just now", c.lastTestHeader())
        clock.advanceBy(5 * 60_000L)
        assertEquals("Last test · 5 min ago", c.lastTestHeader())
    }

    @Test fun forgetHostKeyClearsFingerprintAndBlockedReason() = runTest {
        seed(); settings.setTrustedHostKeyFingerprint("SHA256:abc")
        graph.status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        val c = controller(); c.load()
        c.forgetHostKey()
        assertNull(settings.current().trustedHostKeyFingerprint)
        assertEquals(BlockedReason.NONE, graph.status.status.first().blockedReason)
        val form = c.view.first { it?.form?.canForget == false }!!.form
        assertEquals("None yet", form.trustedKeyText)
    }

    private suspend fun modeOn() {
        settings.setCurrentProject(ProjectName.parse("p")!!)
        commands.startMode()
    }

    @Test fun tagPhotosWritesAndReachesSchedulerWhileModeOn() = runTest {
        seed(); modeOn()
        controller().onTagPhotosChanged(true)
        assertTrue(settings.current().tagPhotos)
        assertTrue(modeScheduler.calls.contains(ModeCall.TriggerUrisChanged(true)))
    }

    @Test fun autoOffDelayWritesAndReachesSchedulerWhileModeOn() = runTest {
        seed(); modeOn()
        val before = modeScheduler.calls.size
        controller().onAutoOffDelayChanged(AutoOffDelay.HOUR_1)
        assertEquals(AutoOffDelay.HOUR_1, settings.current().autoOffDelay)
        assertTrue(modeScheduler.calls.drop(before).any { it is ModeCall.DeadlineChanged })
    }

    @Test fun allowMobileDataWritesAndReschedulesUpload() = runTest {
        seed()
        controller().onAllowMobileDataChanged(true)
        assertTrue(settings.current().allowMobileData)
        assertTrue(upload.calls.contains(FakeUploadScheduler.Call.REQUIRED_NETWORK_CHANGED))
    }

    @Test fun onStopSavesValidFieldsAndSkipsInvalidPort() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.USERNAME, "bob")
        c.onFieldChanged(SettingsField.PROJECTS_FOLDER, "f2")
        c.onFieldChanged(SettingsField.PRIMARY, "p1")
        c.onFieldChanged(SettingsField.BACKUP, "b1")
        c.onFieldChanged(SettingsField.PORT, "0")
        c.onStop()
        val s = settings.current()
        assertEquals("bob", s.username)
        assertEquals("f2", s.projectsFolder)
        assertEquals(listOf(Address("Primary", "p1"), Address("Backup", "b1")), s.addresses)
        assertEquals(22, s.port)
    }

    @Test fun onStopCompletesWhenCallerCancelled() = runTest {
        seed(); val c = controller(); c.load()
        c.onFieldChanged(SettingsField.USERNAME, "bob")
        val job = launch(start = CoroutineStart.UNDISPATCHED) { c.onStop() }
        job.cancel(); job.join()
        assertEquals("bob", settings.current().username)
        assertNotNull(c)
    }
}
