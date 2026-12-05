package dev.clipsync.work

import android.content.Context
import androidx.work.WorkManager
import dev.clipsync.status.SyncRunState
import dev.clipsync.status.SyncStateSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

class AndroidSyncStateSource(context: Context) : SyncStateSource {
    private val appContext = context.applicationContext

    override val state: Flow<SyncRunState> =
        flow { emitAll(UploadWork.stateFlow(WorkManager.getInstance(appContext))) }
}
