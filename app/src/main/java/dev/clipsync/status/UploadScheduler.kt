package dev.clipsync.status

interface UploadScheduler { fun requestUpload(); fun syncNow(); fun requiredNetworkChanged(); fun stopSync() }
