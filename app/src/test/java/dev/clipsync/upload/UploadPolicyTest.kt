package dev.clipsync.upload

import dev.clipsync.data.Settings
import dev.clipsync.testing.FakeNetworkState
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadPolicyTest {
    private val bools = listOf(false, true)

    @Test fun decideTruthTable() {
        for (connected in bools) for (metered in bools) for (mobile in bools) for (now in bools) {
            val expected = when {
                !connected -> Eligibility.NO_NETWORK
                !metered || mobile || now -> Eligibility.ALLOWED
                else -> Eligibility.PAUSED_MOBILE_DATA
            }
            val actual = UploadPolicy.decide(
                Settings(allowMobileData = mobile, uploadNowActive = now),
                FakeNetworkState(connected = connected, metered = metered),
            )
            assertEquals("connected=$connected metered=$metered mobile=$mobile now=$now", expected, actual)
        }
    }

    @Test fun requiredNetworkTruthTable() {
        for (mobile in bools) for (now in bools) {
            val expected = if (mobile || now) RequiredNetwork.ANY else RequiredNetwork.UNMETERED
            assertEquals("mobile=$mobile now=$now", expected,
                UploadPolicy.requiredNetwork(Settings(allowMobileData = mobile, uploadNowActive = now)))
        }
    }

    @Test fun defaultsPauseOnMetered() =
        assertEquals(Eligibility.PAUSED_MOBILE_DATA, UploadPolicy.decide(Settings(), FakeNetworkState(true, true)))

    @Test fun defaultsRequireUnmetered() =
        assertEquals(RequiredNetwork.UNMETERED, UploadPolicy.requiredNetwork(Settings()))
}
