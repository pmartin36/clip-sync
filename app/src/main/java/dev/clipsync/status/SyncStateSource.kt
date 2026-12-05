package dev.clipsync.status

import kotlinx.coroutines.flow.Flow

interface SyncStateSource { val state: Flow<SyncRunState> }
