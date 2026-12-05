package dev.clipsync.work

import androidx.work.Constraints
import androidx.work.NetworkType
import dev.clipsync.upload.RequiredNetwork

object NetworkConstraint {
    fun of(required: RequiredNetwork): Constraints = Constraints.Builder()
        .setRequiredNetworkType(
            when (required) {
                RequiredNetwork.ANY -> NetworkType.CONNECTED
                RequiredNetwork.UNMETERED -> NetworkType.UNMETERED
            },
        )
        .build()
}
