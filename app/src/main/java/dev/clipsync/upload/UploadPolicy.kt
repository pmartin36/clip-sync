package dev.clipsync.upload

import dev.clipsync.data.Settings

enum class Eligibility { ALLOWED, PAUSED_MOBILE_DATA, NO_NETWORK }
enum class RequiredNetwork { ANY, UNMETERED }

object UploadPolicy {
    fun decide(settings: Settings, network: NetworkState): Eligibility = when {
        !network.isConnected() -> Eligibility.NO_NETWORK
        !network.isMetered() || settings.allowMobileData || settings.uploadNowActive -> Eligibility.ALLOWED
        else -> Eligibility.PAUSED_MOBILE_DATA
    }
    fun requiredNetwork(settings: Settings): RequiredNetwork = 
        if (settings.allowMobileData || settings.uploadNowActive) RequiredNetwork.ANY else RequiredNetwork.UNMETERED
}
