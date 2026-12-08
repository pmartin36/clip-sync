package dev.clipsync.ui

import android.content.Context
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import dev.clipsync.data.Address
import dev.clipsync.status.ColorToken
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.Commands
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.core.FakeClock
import dev.clipsync.gallery.GalleryActivity
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.SourceScan
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.work.ModeEnforcerRegistry
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val stores = TestStores()
    private val clock = FakeClock(7_000_000L)
    private val upload = FakeUploadScheduler()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val launched = mutableListOf<ActivityController<MainActivity>>()
    private var installed = false

    @After fun tearDown() {
        launched.forEach { it.destroy() }
        launched.clear()
        AppGraphs.reset(); FirstRunGraph.reset(); CommandsGraph.reset(); ModeEnforcerRegistry.reset()
    }

    private fun install() {
        if (installed) return
        installed = true
        val graph = TestAppGraph(stores, clock = clock, uploadScheduler = upload)
        AppGraphs.install(graph)
        CommandsGraph.install(
            Commands(
                graph.modeController, FakeModeScheduler(), upload, graph.untag, stores.settingsRepository, graph.status,
                { null }, stores.sessionDao, stores.taggedItemDao, clock,
            ),
        )
    }

    private fun launch(): MainActivity {
        install()
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        launched += controller
        val activity = controller.setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        return activity
    }

    private fun componentStarts(a: MainActivity): List<String> {
        val names = mutableListOf<String>()
        while (true) {
            val i = shadowOf(a).nextStartedActivity ?: break
            i.component?.className?.let { names += it }
        }
        return names
    }

    private fun assertStarted(a: MainActivity, target: Class<*>) {
        val started = shadowOf(a).nextStartedActivity
        assertEquals(target.name, started.component!!.className)
        assertEquals(0, started.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test fun launchesAndStaysOpen() = assertFalse(launch().isFinishing)

    @Test fun openSettingsStartsSettingsActivity() {
        val a = launch(); a.openSettings(); assertStarted(a, SettingsActivity::class.java)
    }

    @Test fun openGalleryStartsGalleryActivity() {
        val a = launch(); a.openGallery(); assertStarted(a, GalleryActivity::class.java)
    }

    @Test fun openPickerStartsPickerActivity() {
        val a = launch(); a.openPicker(); assertStarted(a, PickerActivity::class.java)
    }

    @Test fun playWithNoProjectStartsPicker() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); a.play()
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (shadowOf(a).peekNextStartedActivity() != null) return@repeat
            Thread.sleep(50)
        }
        assertStarted(a, PickerActivity::class.java)
    }

    @Test fun playWithProjectOpensCameraInVideoMode() {
        seed(media = true, notifications = true, address = true)
        runBlocking { stores.settingsRepository.setCurrentProject(dev.clipsync.data.ProjectName.parse("ep3")!!) }
        val a = launch(); a.play()
        var started: Intent? = null
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (started == null) started = shadowOf(a).nextStartedActivity
            if (started != null) return@repeat
            Thread.sleep(50)
        }
        assertEquals(android.provider.MediaStore.INTENT_ACTION_VIDEO_CAMERA, started?.action)
    }

    private fun seed(media: Boolean = false, notifications: Boolean = false, address: Boolean = false) = runBlocking {
        val r = stores.settingsRepository
        if (media) r.setMediaAnswered()
        if (notifications) r.setNotificationsAnswered()
        if (address) r.setAddresses(listOf(Address("home", "10.0.0.2")))
    }

    private fun grant(vararg p: String) = shadowOf(context as android.app.Application).grantPermissions(*p)

    private fun settle(@Suppress("UNUSED_PARAMETER") a: MainActivity) = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) }

    private fun deliver(a: MainActivity, grantResult: Int = -1) {
        val req = shadowOf(a).lastRequestedPermission
        a.onRequestPermissionsResult(req.requestCode, req.requestedPermissions, IntArray(req.requestedPermissions.size) { grantResult })
        settle(a)
    }

    private fun requested(a: MainActivity) = shadowOf(a).lastRequestedPermission?.requestedPermissions?.toList()

    @Test fun noGrantsRequestsMediaFirst() {
        val a = launch(); settle(a)
        assertEquals(listOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES), requested(a))
        assertEquals(emptyList<String>(), componentStarts(a))
    }

    @Test fun mediaResultLeadsToNotificationsRequest() {
        val a = launch(); settle(a); deliver(a)
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), requested(a))
    }

    @Test fun mediaResultIsRemembered() {
        val a = launch(); settle(a); deliver(a)
        assertTrue(runBlocking { stores.settingsRepository.firstRunAnswers.first() }.media)
    }

    @Test fun notificationsResultWithNoAddressesOpensSettings() {
        val a = launch(); settle(a); deliver(a); deliver(a)
        assertStarted(a, SettingsActivity::class.java)
        assertEquals(dev.clipsync.data.FirstRunAnswers(true, true), runBlocking { stores.settingsRepository.firstRunAnswers.first() })
    }

    @Test fun answeredWithNoAddressesOpensSettingsWithoutRequest() {
        seed(media = true, notifications = true)
        val a = launch(); settle(a)
        assertNull(requested(a))
        assertStarted(a, SettingsActivity::class.java)
    }

    @Test fun settingsOpensOnlyOncePerProcess() {
        seed(media = true, notifications = true)
        val first = launch(); settle(first)
        assertEquals(listOf(SettingsActivity::class.java.name), componentStarts(first))
        val second = launch(); settle(second)
        assertEquals(emptyList<String>(), componentStarts(second))
    }

    @Test fun answeredWithAddressesStartsNothing() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); settle(a)
        assertNull(requested(a))
        assertNull(shadowOf(a).peekNextStartedActivity())
    }

    @Test fun partialGrantShowsWarningBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val a = launch(); settle(a)
        assertEquals("Full media access is needed to tag clips automatically.", a.mediaBanner!!.text)
        assertEquals(ColorToken.WARNING, a.mediaBanner!!.color)
    }

    private fun rationale(vararg p: String) =
        p.forEach { shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(it, true) }

    private val videoImages = listOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)

    private fun partialLaunch(): MainActivity {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        return launch().also { settle(it) }
    }

    @Test fun allowAllWithVideoRationaleRequestsMediaAgain() {
        rationale(Manifest.permission.READ_MEDIA_VIDEO)
        val a = partialLaunch()
        a.onBannerAction(BannerAction.ALLOW_ALL)
        assertEquals(videoImages, requested(a))
        assertNotEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(a).peekNextStartedActivity()?.action)
    }

    @Test fun allowAllWithImagesRationaleRequestsMediaAgain() {
        rationale(Manifest.permission.READ_MEDIA_IMAGES)
        val a = partialLaunch()
        a.onBannerAction(BannerAction.ALLOW_ALL)
        assertEquals(videoImages, requested(a))
        assertNotEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(a).peekNextStartedActivity()?.action)
    }

    @Test fun allowAllWithoutRationaleOpensAppDetails() {
        val a = partialLaunch()
        a.onBannerAction(BannerAction.ALLOW_ALL)
        assertNull(requested(a))
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.action)
        assertEquals(Uri.parse("package:dev.clipsync"), i.data)
    }

    private val legacy = listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    private val deniedText = "Media access is needed to tag clips."

    @Config(sdk = [31]) @Test fun sdk31RequestsLegacyStorageFirst() {
        val a = launch(); settle(a)
        assertEquals(legacy, requested(a))
    }

    @Config(sdk = [32]) @Test fun sdk32RequestsLegacyStorageFirst() {
        val a = launch(); settle(a)
        assertEquals(legacy, requested(a))
    }

    @Config(sdk = [31]) @Test fun sdk31LegacyGrantHasNoBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        val a = launch(); settle(a)
        assertNull(a.mediaBanner)
    }

    @Config(sdk = [32]) @Test fun sdk32LegacyGrantHasNoBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        val a = launch(); settle(a)
        assertNull(a.mediaBanner)
    }

    @Config(sdk = [31]) @Test fun sdk31WithoutLegacyGrantShowsDeniedBanner() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); settle(a)
        assertEquals(deniedText, a.mediaBanner!!.text)
    }

    @Config(sdk = [32]) @Test fun sdk32WithoutLegacyGrantShowsDeniedBanner() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); settle(a)
        assertEquals(deniedText, a.mediaBanner!!.text)
    }

    @Config(sdk = [33]) @Test fun sdk33RequestsVideoAndImages() {
        val a = launch(); settle(a)
        assertEquals(videoImages, requested(a))
    }

    @Config(sdk = [33]) @Test fun sdk33LegacyGrantAloneShowsDeniedBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        val a = launch(); settle(a)
        assertEquals(deniedText, a.mediaBanner!!.text)
    }

    @Test fun sdk36LegacyGrantAloneShowsDeniedBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        val a = launch(); settle(a)
        assertEquals(deniedText, a.mediaBanner!!.text)
    }

    @Test fun deniedBannerIsWarning() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); settle(a)
        assertEquals("Media access is needed to tag clips.", a.mediaBanner!!.text)
        assertEquals(ColorToken.WARNING, a.mediaBanner!!.color)
    }

    @Test fun openSettingsBannerActionStartsAppDetails() {
        seed(media = true, notifications = true, address = true)
        val a = launch(); settle(a)
        a.onBannerAction(BannerAction.OPEN_SETTINGS)
        val i = shadowOf(a).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.action)
        assertEquals(Uri.parse("package:dev.clipsync"), i.data)
    }

    @Test fun fullMediaHasNoBanner() {
        seed(media = true, notifications = true, address = true)
        grant(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.POST_NOTIFICATIONS)
        val a = launch(); settle(a)
        assertNull(a.mediaBanner)
    }

    @Test fun sourceHasNoAppScope() {
        val src = SourceScan.mainKotlinFiles().first { it.name == "MainActivity.kt" }.readText()
        assertTrue(!SourceScan.codeOnly(src).contains("appScope") && !SourceScan.codeOnly(src).contains("GlobalScope"))
    }
}
