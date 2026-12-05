package dev.clipsync.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.clipsync.upload.NetworkState

class AndroidNetworkState(context: Context) : NetworkState {
    private val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    private fun caps(): NetworkCapabilities? = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }

    override fun isConnected(): Boolean = caps()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    override fun isMetered(): Boolean = caps()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
}
