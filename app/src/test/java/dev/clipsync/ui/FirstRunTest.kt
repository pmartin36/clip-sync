package dev.clipsync.ui

import android.Manifest
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.status.ColorToken
import dev.clipsync.status.NotificationAction
import dev.clipsync.status.StatusCopy
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.app.AppGraphs
import dev.clipsync.ui.format.Formatters
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FirstRunTest {
    @get:Rule val stores = TestStores()
    private val copy = StatusCopy(Formatters(FakeClock(0L), ZoneOffset.UTC))

    @After fun tearDown() { AppGraphs.reset(); FirstRunGraph.reset() }

    private fun firstRun() = FirstRun(stores.settingsRepository, copy)
    private val none = Grants(video = false, images = false, userSelected = false, notifications = false)
    private val full = none.copy(video = true, images = true)
    private val partial = none.copy(userSelected = true)

    private suspend fun answerAll(f: FirstRun) { f.mediaAnswered(); f.notificationsAnswered() }
    private suspend fun withAddress() = stores.settingsRepository.setAddresses(listOf(Address("home", "10.0.0.2")))

    private val videoImages = arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
    private val legacy = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    @Test fun mediaRequestSdk31IsLegacyStorage() = assertArrayEquals(legacy, FirstRun.mediaRequest(31))

    @Test fun mediaRequestSdk32IsLegacyStorage() = assertArrayEquals(legacy, FirstRun.mediaRequest(32))

    @Test fun mediaRequestSdk33IsVideoAndImages() = assertArrayEquals(videoImages, FirstRun.mediaRequest(33))

    @Test fun mediaRequestSdk36IsVideoAndImages() = assertArrayEquals(videoImages, FirstRun.mediaRequest(36))

    private fun step(sdk: Int = 36, vararg rationale: String) = FirstRun.allowAll({ it in rationale }, sdk)

    @Test fun allowAllWithoutRationaleOpensAppDetails() = assertEquals(AllowAllStep.OPEN_APP_DETAILS, step())

    @Test fun allowAllVideoRationaleRequests() =
        assertEquals(AllowAllStep.REQUEST_MEDIA, step(36, Manifest.permission.READ_MEDIA_VIDEO))

    @Test fun allowAllImagesRationaleRequests() =
        assertEquals(AllowAllStep.REQUEST_MEDIA, step(36, Manifest.permission.READ_MEDIA_IMAGES))

    @Test fun allowAllBothRationaleRequests() =
        assertEquals(AllowAllStep.REQUEST_MEDIA, step(36, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES))

    @Test fun allowAllUnrelatedRationaleOpensAppDetails() =
        assertEquals(AllowAllStep.OPEN_APP_DETAILS, step(36, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_EXTERNAL_STORAGE))

    @Test fun allowAllLegacyRationaleRequestsAtSdk32() =
        assertEquals(AllowAllStep.REQUEST_MEDIA, step(32, Manifest.permission.READ_EXTERNAL_STORAGE))

    @Test fun allowAllLegacyRationaleIgnoredAtSdk33() =
        assertEquals(AllowAllStep.OPEN_APP_DETAILS, step(33, Manifest.permission.READ_EXTERNAL_STORAGE))

    @Test fun nothingGrantedNothingAskedAsksMedia() = runTest { assertEquals(FirstRunStep.REQUEST_MEDIA, firstRun().next(none)) }

    @Test fun fullMediaSkipsToNotifications() = runTest { assertEquals(FirstRunStep.REQUEST_NOTIFICATIONS, firstRun().next(full)) }

    @Test fun mediaAnsweredAsksNotifications() = runTest {
        val f = firstRun(); f.mediaAnswered()
        assertEquals(FirstRunStep.REQUEST_NOTIFICATIONS, f.next(none))
    }

    @Test fun partialMediaUnansweredAsksMedia() = runTest { assertEquals(FirstRunStep.REQUEST_MEDIA, firstRun().next(partial)) }

    @Test fun mediaDeniedIsNotAskedAgainByNewInstance() = runTest {
        firstRun().mediaAnswered()
        assertEquals(FirstRunStep.REQUEST_NOTIFICATIONS, firstRun().next(none))
    }

    @Test fun mediaAnswerSurvivesStoreReopen() = runTest {
        firstRun().mediaAnswered()
        stores.reopenSettingsStore()
        assertEquals(FirstRunStep.REQUEST_NOTIFICATIONS, firstRun().next(none))
    }

    @Test fun notificationsDeniedIsNotAskedAgainByNewInstance() = runTest {
        withAddress(); answerAll(firstRun())
        assertEquals(FirstRunStep.NONE, firstRun().next(none))
    }

    @Test fun notificationsAlreadyGrantedIsNotAsked() = runTest {
        val f = firstRun(); f.mediaAnswered()
        assertEquals(FirstRunStep.OPEN_SETTINGS, f.next(none.copy(notifications = true)))
    }

    @Test fun noAddressesOpensSettingsOncePerInstance() = runTest {
        val f = firstRun(); answerAll(f)
        assertEquals(FirstRunStep.OPEN_SETTINGS, f.next(none))
        assertEquals(FirstRunStep.NONE, f.next(none))
        assertEquals(FirstRunStep.OPEN_SETTINGS, firstRun().next(none))
    }

    @Test fun addressesConfiguredNeverOpensSettings() = runTest {
        withAddress(); val f = firstRun(); answerAll(f)
        assertEquals(FirstRunStep.NONE, f.next(none))
    }

    @Test fun addressCheckDoesNotConsumeTheSettingsLatch() = runTest {
        withAddress(); val f = firstRun(); answerAll(f)
        f.next(none)
        stores.settingsRepository.setAddresses(emptyList())
        assertEquals(FirstRunStep.OPEN_SETTINGS, f.next(none))
    }

    @Test fun pendingMediaWinsOverSettings() = runTest {
        val f = firstRun(); f.notificationsAnswered()
        assertEquals(FirstRunStep.REQUEST_MEDIA, f.next(none))
    }

    @Test fun pendingNotificationsWinOverSettings() = runTest {
        val f = firstRun(); f.mediaAnswered()
        assertEquals(FirstRunStep.REQUEST_NOTIFICATIONS, f.next(none))
    }

    @Test fun partialBannerText() = runTest {
        assertEquals("Full media access is needed to tag clips automatically.", firstRun().banner(partial)!!.text)
    }

    @Test fun partialBannerAction() {
        val b = firstRun().banner(partial)!!
        assertEquals("Allow all", b.actionLabel)
        assertEquals(BannerAction.ALLOW_ALL, b.action)
    }

    @Test fun partialBannerIsWarning() = assertEquals(ColorToken.WARNING, firstRun().banner(partial)!!.color)

    @Test fun deniedBannerText() = assertEquals("Media access is needed to tag clips.", firstRun().banner(none)!!.text)

    @Test fun deniedBannerAction() {
        val b = firstRun().banner(none)!!
        assertEquals(copy.actionLabel(NotificationAction.OPEN_SETTINGS), b.actionLabel)
        assertEquals("Open settings", b.actionLabel)
        assertEquals(BannerAction.OPEN_SETTINGS, b.action)
    }

    @Test fun deniedBannerIsWarning() = assertEquals(ColorToken.WARNING, firstRun().banner(none)!!.color)

    @Test fun fullMediaHasNoBanner() = assertNull(firstRun().banner(full))

    @Test fun fullMediaWithUserSelectedHasNoBanner() = assertNull(firstRun().banner(full.copy(userSelected = true)))

    @Test fun videoOnlyWithUserSelectedIsPartial() =
        assertEquals(BannerAction.ALLOW_ALL, firstRun().banner(partial.copy(video = true))!!.action)

    private val app get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun readReflectsUserSelectedOnly() {
        shadowOf(app as android.app.Application).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(partial, Grants.read(app))
    }

    @Test fun readReflectsFullMedia() {
        shadowOf(app as android.app.Application).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        assertTrue(Grants.read(app).fullMedia)
    }

    private fun grantApp(vararg p: String) = shadowOf(app as android.app.Application).grantPermissions(*p)

    @Test fun legacyStorageIsFullMediaAtSdk31() {
        grantApp(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertTrue(Grants.read(app, 31).fullMedia)
    }

    @Test fun legacyStorageIsFullMediaAtSdk32() {
        grantApp(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertTrue(Grants.read(app, 32).fullMedia)
    }

    @Test fun nothingGrantedIsNotFullMediaAtSdk31() = assertFalse(Grants.read(app, 31).fullMedia)

    @Test fun nothingGrantedIsNotFullMediaAtSdk32() = assertFalse(Grants.read(app, 32).fullMedia)

    @Test fun legacyStorageAloneIsNotFullMediaAtSdk33() {
        grantApp(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertFalse(Grants.read(app, 33).fullMedia)
    }

    @Test fun legacyStorageAloneIsNotFullMediaAtSdk36() {
        grantApp(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertFalse(Grants.read(app, 36).fullMedia)
    }

    @Test fun videoAndImagesAreFullMediaAtSdk33() {
        grantApp(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        assertTrue(Grants.read(app, 33).fullMedia)
    }

    @Test fun specNamesLegacyStorageAndAppSettingsFallback() {
        val section = File("../docs/spec.md").readText().substringAfter("## Permissions and first run").substringBefore("\n## ")
        assertTrue(section.contains("READ_EXTERNAL_STORAGE"))
        assertTrue(section.contains("maxSdkVersion 32"))
        assertTrue(section.contains("app info") || section.contains("system settings"))
    }

    @Test fun readReflectsNotifications() {
        shadowOf(app as android.app.Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(Grants.read(app).notifications)
    }

    @Test fun graphCachesPerInstalledGraphAndResets() {
        AppGraphs.install(TestAppGraph(stores))
        val a = FirstRunGraph.firstRun(app)
        assertSame(a, FirstRunGraph.firstRun(app))
        FirstRunGraph.reset()
        assertNotSame(a, FirstRunGraph.firstRun(app))
    }
}
