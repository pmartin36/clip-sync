package dev.clipsync.ssh

import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.UploadScheduler

class ForgetHostKey(
    private val settings: SettingsRepository,
    private val status: StatusRepository,
    private val items: TaggedItemDao,
    private val scheduler: UploadScheduler,
) {
    suspend operator fun invoke() {
        settings.setTrustedHostKeyFingerprint(null)
        status.setBlocked(BlockedReason.NONE)
        if (items.hasPending()) scheduler.requestUpload()
    }
}
