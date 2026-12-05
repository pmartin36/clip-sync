package dev.clipsync.work

import androidx.work.NetworkType
import dev.clipsync.upload.RequiredNetwork
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkConstraintTest {
    @Test fun anyMapsToConnected() =
        assertEquals(NetworkType.CONNECTED, NetworkConstraint.of(RequiredNetwork.ANY).requiredNetworkType)

    @Test fun unmeteredMapsToUnmetered() =
        assertEquals(NetworkType.UNMETERED, NetworkConstraint.of(RequiredNetwork.UNMETERED).requiredNetworkType)
}
