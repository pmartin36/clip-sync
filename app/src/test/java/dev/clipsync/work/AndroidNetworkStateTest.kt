package dev.clipsync.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class AndroidNetworkStateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val shadow = shadowOf(cm)

    private fun setActive(vararg caps: Int) {
        val nc = ShadowNetworkCapabilities.newInstance()
        val sc = Shadow.extract<ShadowNetworkCapabilities>(nc)
        caps.forEach { sc.addCapability(it) }
        shadow.setNetworkCapabilities(cm.activeNetwork, nc)
    }

    @Test fun unmeteredNetwork() {
        setActive(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val s = AndroidNetworkState(context)
        assertEquals(true, s.isConnected())
        assertEquals(false, s.isMetered())
    }

    @Test fun meteredNetwork() {
        setActive(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val s = AndroidNetworkState(context)
        assertEquals(true, s.isConnected())
        assertEquals(true, s.isMetered())
    }

    @Test fun notValidatedStillConnected() {
        setActive(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        assertEquals(true, AndroidNetworkState(context).isConnected())
    }

    @Test fun noInternetCapabilityIsNotConnected() {
        setActive(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        assertEquals(false, AndroidNetworkState(context).isConnected())
    }

    @Test fun noActiveNetwork() {
        shadow.setDefaultNetworkActive(false)
        val s = AndroidNetworkState(context)
        assertEquals(false, s.isConnected())
        assertEquals(true, s.isMetered())
    }
}
