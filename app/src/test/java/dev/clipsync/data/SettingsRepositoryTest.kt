package dev.clipsync.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import dev.clipsync.testing.TestStores
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsRepositoryTest {
    @get:Rule val stores = TestStores()
    private val repo get() = stores.settingsRepository

    @Test fun defaultsOnEmptyStore() = runTest {
        val s = repo.current()
        assertEquals("", s.username)
        assertEquals("~/Videos/YouTube", s.projectsFolder)
        assertEquals(22, s.port)
        assertEquals(emptyList<Address>(), s.addresses)
        assertEquals(false, s.allowMobileData)
        assertEquals(false, s.tagPhotos)
        assertEquals(AutoOffDelay.HOUR_2, s.autoOffDelay)
        assertNull(s.currentProject)
        assertNull(s.trustedHostKeyFingerprint)
        assertEquals(false, s.uploadNowActive)
    }

    @Test fun usernameRoundTrips() = runTest { repo.setUsername("paul"); assertEquals("paul", repo.current().username) }
    @Test fun projectsFolderRoundTrips() = runTest { repo.setProjectsFolder("~/x"); assertEquals("~/x", repo.current().projectsFolder) }
    @Test fun portRoundTrips() = runTest { repo.setPort(2222); assertEquals(2222, repo.current().port) }
    @Test fun allowMobileDataRoundTrips() = runTest { repo.setAllowMobileData(true); assertEquals(true, repo.current().allowMobileData) }
    @Test fun tagPhotosRoundTrips() = runTest { repo.setTagPhotos(true); assertEquals(true, repo.current().tagPhotos) }

    @Test fun uploadNowActiveRoundTrips() = runTest {
        repo.setUploadNowActive(true)
        assertEquals(true, repo.current().uploadNowActive)
        repo.setUploadNowActive(false)
        assertEquals(false, repo.current().uploadNowActive)
    }

    @Test fun uploadNowActiveStoredUnderItsSpecKey() = runTest {
        repo.setUploadNowActive(true)
        assertEquals(true, stores.settingsStore.data.first()[booleanPreferencesKey("uploadNowActive")])
    }

    @Test fun everyAutoOffDelayRoundTrips() = runTest {
        for (d in AutoOffDelay.entries) {
            repo.setAutoOffDelay(d)
            assertEquals(d, repo.current().autoOffDelay)
        }
    }

    @Test fun currentProjectRoundTripsAndClears() = runTest {
        repo.setCurrentProject(ProjectName.parse("ep3"))
        assertEquals("ep3", repo.current().currentProject?.value)
        repo.setCurrentProject(null)
        assertNull(repo.current().currentProject)
    }

    @Test fun fingerprintRoundTripsAndClears() = runTest {
        repo.setTrustedHostKeyFingerprint("SHA256:abc")
        assertEquals("SHA256:abc", repo.current().trustedHostKeyFingerprint)
        repo.setTrustedHostKeyFingerprint(null)
        assertNull(repo.current().trustedHostKeyFingerprint)
    }

    @Test fun addressOrderPreserved() = runTest {
        val list = listOf(Address("b", "2.2.2.2"), Address("a", "1.1.1.1"), Address("c", "h.local"))
        repo.setAddresses(list)
        assertEquals(list, repo.current().addresses)
    }

    @Test fun addressWithSpecialCharactersSurvives() = runTest {
        val list = listOf(Address("a,b|c=d. e\nf", "h,o|s=t. x\ny"))
        repo.setAddresses(list)
        assertEquals(list, repo.current().addresses)
    }

    @Test fun shrinkingAddressesLeavesNoStaleEntries() = runTest {
        repo.setAddresses(listOf(Address("a", "1"), Address("b", "2"), Address("c", "3")))
        repo.setAddresses(listOf(Address("z", "9")))
        assertEquals(listOf(Address("z", "9")), repo.current().addresses)
    }

    @Test fun emptyAddressListReadsEmpty() = runTest {
        repo.setAddresses(listOf(Address("a", "1")))
        repo.setAddresses(emptyList())
        assertEquals(emptyList<Address>(), repo.current().addresses)
    }

    @Test fun valuesSurviveReopeningTheStore() = runTest {
        repo.setUsername("paul"); repo.setPort(2200)
        repo.setAddresses(listOf(Address("a", "1")))
        repo.setCurrentProject(ProjectName.parse("ep3"))
        val before = repo.current()
        val reopened = SettingsRepository(stores.reopenSettingsStore())
        assertEquals(before, reopened.current())
        assertEquals("paul", reopened.current().username)
    }

    @Test fun currentProjectFlowEmitsNullThenNewProject() = runTest {
        assertNull(repo.currentProject.first())
        repo.setCurrentProject(ProjectName.parse("ep3"))
        assertEquals("ep3", repo.currentProject.first()?.value)
    }

    @Test fun autoOffDelayMillis() {
        assertEquals(1_800_000L, AutoOffDelay.MIN_30.millis)
        assertEquals(3_600_000L, AutoOffDelay.HOUR_1.millis)
        assertEquals(7_200_000L, AutoOffDelay.HOUR_2.millis)
        assertEquals(14_400_000L, AutoOffDelay.HOUR_4.millis)
        assertNull(AutoOffDelay.NEVER.millis)
    }

    @Test fun firstRunAnswersDefaultToFalse() = runTest { assertEquals(FirstRunAnswers(false, false), repo.firstRunAnswers.first()) }

    @Test fun mediaAnsweredRoundTripsAlone() = runTest {
        repo.setMediaAnswered()
        assertEquals(FirstRunAnswers(media = true, notifications = false), repo.firstRunAnswers.first())
    }

    @Test fun notificationsAnsweredRoundTripsAlone() = runTest {
        repo.setNotificationsAnswered()
        assertEquals(FirstRunAnswers(media = false, notifications = true), repo.firstRunAnswers.first())
    }

    @Test fun firstRunAnswersSurviveReopen() = runTest {
        repo.setMediaAnswered(); repo.setNotificationsAnswered()
        stores.reopenSettingsStore()
        assertEquals(FirstRunAnswers(true, true), repo.firstRunAnswers.first())
    }

    @Test fun firstRunAnswersUseStableKeys() = runTest {
        repo.setMediaAnswered(); repo.setNotificationsAnswered()
        val prefs = stores.settingsStore.data.first()
        assertEquals(true, prefs[booleanPreferencesKey("firstRun.mediaAnswered")])
        assertEquals(true, prefs[booleanPreferencesKey("firstRun.notificationsAnswered")])
    }

    @Test fun firstRunAnswersLeaveSettingsAtDefaults() = runTest {
        repo.setMediaAnswered(); repo.setNotificationsAnswered()
        assertEquals(Settings(), repo.current())
    }
}
