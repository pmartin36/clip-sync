package dev.clipsync.work

import androidx.work.ExistingWorkPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestPolicyTest {
    @Test fun newWorkNone() = assertEquals(Plan.Enqueue(ExistingWorkPolicy.KEEP, false), RequestPolicy.decide(RequestKind.NEW_WORK, UploadJobState.NONE))
    @Test fun newWorkWaiting() = assertEquals(Plan.NoCall, RequestPolicy.decide(RequestKind.NEW_WORK, UploadJobState.WAITING))
    @Test fun newWorkRunning() = assertEquals(Plan.FollowUp(ExistingWorkPolicy.APPEND_OR_REPLACE), RequestPolicy.decide(RequestKind.NEW_WORK, UploadJobState.RUNNING))
    @Test fun manualSyncNone() = assertEquals(Plan.Enqueue(ExistingWorkPolicy.KEEP, true), RequestPolicy.decide(RequestKind.MANUAL_SYNC, UploadJobState.NONE))
    @Test fun manualSyncWaiting() = assertEquals(Plan.Enqueue(ExistingWorkPolicy.REPLACE, true), RequestPolicy.decide(RequestKind.MANUAL_SYNC, UploadJobState.WAITING))
    @Test fun manualSyncRunning() = assertEquals(Plan.FollowUp(ExistingWorkPolicy.APPEND_OR_REPLACE), RequestPolicy.decide(RequestKind.MANUAL_SYNC, UploadJobState.RUNNING))
    @Test fun networkChangedNone() = assertEquals(Plan.Enqueue(ExistingWorkPolicy.KEEP, false), RequestPolicy.decide(RequestKind.NETWORK_CHANGED, UploadJobState.NONE))
    @Test fun networkChangedWaiting() = assertEquals(Plan.Enqueue(ExistingWorkPolicy.REPLACE, false), RequestPolicy.decide(RequestKind.NETWORK_CHANGED, UploadJobState.WAITING))
    @Test fun networkChangedRunning() = assertEquals(Plan.FollowUp(ExistingWorkPolicy.REPLACE), RequestPolicy.decide(RequestKind.NETWORK_CHANGED, UploadJobState.RUNNING))
}
