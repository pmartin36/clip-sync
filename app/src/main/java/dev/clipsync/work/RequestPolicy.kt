package dev.clipsync.work

import androidx.work.ExistingWorkPolicy

enum class RequestKind { NEW_WORK, MANUAL_SYNC, NETWORK_CHANGED }

sealed interface Plan {
    data object NoCall : Plan
    data class Enqueue(val policy: ExistingWorkPolicy, val expedited: Boolean) : Plan

    /** RUNNING: set the follow-up flag; if the gate is closed, enqueue one normal request with [gateClosedPolicy]. */
    data class FollowUp(val gateClosedPolicy: ExistingWorkPolicy) : Plan
}

object RequestPolicy {
    fun decide(kind: RequestKind, current: UploadJobState): Plan = when (kind) {
        RequestKind.NEW_WORK -> when (current) {
            UploadJobState.NONE -> Plan.Enqueue(ExistingWorkPolicy.KEEP, expedited = false)
            UploadJobState.WAITING -> Plan.NoCall
            UploadJobState.RUNNING -> Plan.FollowUp(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        RequestKind.MANUAL_SYNC -> when (current) {
            UploadJobState.NONE -> Plan.Enqueue(ExistingWorkPolicy.KEEP, expedited = true)
            UploadJobState.WAITING -> Plan.Enqueue(ExistingWorkPolicy.REPLACE, expedited = true)
            UploadJobState.RUNNING -> Plan.FollowUp(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        RequestKind.NETWORK_CHANGED -> when (current) {
            UploadJobState.NONE -> Plan.Enqueue(ExistingWorkPolicy.KEEP, expedited = false)
            UploadJobState.WAITING -> Plan.Enqueue(ExistingWorkPolicy.REPLACE, expedited = false)
            UploadJobState.RUNNING -> Plan.FollowUp(ExistingWorkPolicy.REPLACE)
        }
    }
}
