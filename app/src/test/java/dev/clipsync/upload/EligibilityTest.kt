package dev.clipsync.upload

import dev.clipsync.data.db.ItemState
import dev.clipsync.status.BlockedReason
import dev.clipsync.testing.TestStores
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EligibilityTest {
    @get:Rule val stores = TestStores()
    private val f by lazy { EngineFixture(stores) }
    @After fun tearDown() { f.close() }

    private suspend fun blocked() = f.status.status.first().blockedReason
    private suspend fun pending() { f.enqueue("a.mp4", f.bytes(100)) }

    @Test fun meteredWithoutPermissionPersistsPausedMobileData() = runTest {
        f.configure(); pending(); f.network.metered = true
        assertEquals(Eligibility.PAUSED_MOBILE_DATA, f.engine().evaluateEligibility(f.network))
        assertEquals(BlockedReason.PAUSED_MOBILE_DATA, blocked())
    }

    @Test fun pausedRunReturnsPausedWithoutConnecting() = runTest {
        f.configure(); pending(); f.network.metered = true
        assertEquals(RunResult.PAUSED, f.engine().run(f.network) { false })
        assertEquals(0, f.server.sessionsOpened)
    }

    @Test fun meteredWithMobileDataAllowedIsAllowed() = runTest {
        f.configure(); pending(); f.network.metered = true
        stores.settingsRepository.setAllowMobileData(true)
        assertEquals(Eligibility.ALLOWED, f.engine().evaluateEligibility(f.network))
    }

    @Test fun meteredWithUploadNowIsAllowed() = runTest {
        f.configure(); pending(); f.network.metered = true
        stores.settingsRepository.setUploadNowActive(true)
        assertEquals(Eligibility.ALLOWED, f.engine().evaluateEligibility(f.network))
    }

    @Test fun noNetworkPersistsNoRoute() = runTest {
        f.configure(); pending(); f.network.connected = false
        assertEquals(Eligibility.NO_NETWORK, f.engine().evaluateEligibility(f.network))
        assertEquals(BlockedReason.NO_ROUTE, blocked())
    }

    @Test fun noNetworkRunReturnsNoNetworkWithoutConnecting() = runTest {
        f.configure(); pending(); f.network.connected = false
        assertEquals(RunResult.NO_NETWORK, f.engine().run(f.network) { false })
        assertEquals(0, f.server.sessionsOpened)
    }

    @Test fun allowedClearsPausedMobileData() = runTest {
        f.configure(); pending(); f.status.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.NONE, blocked())
    }

    @Test fun allowedLeavesNoRouteUnchanged() = runTest {
        f.configure(); pending(); f.status.setBlocked(BlockedReason.NO_ROUTE)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.NO_ROUTE, blocked())
    }

    @Test fun hostKeyChangedSurvivesPausedMobileData() = runTest {
        f.configure(); pending(); f.network.metered = true; f.status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.HOST_KEY_CHANGED, blocked())
    }

    @Test fun hostKeyChangedSurvivesNoNetwork() = runTest {
        f.configure(); pending(); f.network.connected = false; f.status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.HOST_KEY_CHANGED, blocked())
    }

    @Test fun hostKeyChangedSurvivesAllowed() = runTest {
        f.configure(); pending(); f.status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.HOST_KEY_CHANGED, blocked())
    }

    @Test fun nothingPendingPersistsNothingForPaused() = runTest {
        f.configure(); f.network.metered = true; f.status.setBlocked(BlockedReason.NO_ROUTE)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.NO_ROUTE, blocked())
    }

    @Test fun nothingPendingPersistsNothingForNoNetwork() = runTest {
        f.configure(); f.network.connected = false; f.status.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.PAUSED_MOBILE_DATA, blocked())
    }

    @Test fun onlyDoneRowsPersistNothingForAllowed() = runTest {
        f.configure(); f.enqueue("a.mp4", f.bytes(10), state = ItemState.DONE)
        f.status.setBlocked(BlockedReason.PAUSED_MOBILE_DATA)
        f.engine().evaluateEligibility(f.network)
        assertEquals(BlockedReason.PAUSED_MOBILE_DATA, blocked())
    }

    @Test fun uploadingRowResetOnPausedRun() = runTest {
        f.configure(); f.network.metered = true
        val id = f.enqueue("a.mp4", f.bytes(10), state = ItemState.UPLOADING)
        assertEquals(RunResult.PAUSED, f.engine().run(f.network) { false })
        assertEquals(ItemState.QUEUED, stores.taggedItemDao.byId(id)!!.state)
    }

    @Test fun uploadingRowResetOnNoNetworkRun() = runTest {
        f.configure(); f.network.connected = false
        val id = f.enqueue("a.mp4", f.bytes(10), state = ItemState.UPLOADING)
        assertEquals(RunResult.NO_NETWORK, f.engine().run(f.network) { false })
        assertEquals(ItemState.QUEUED, stores.taggedItemDao.byId(id)!!.state)
    }
}
