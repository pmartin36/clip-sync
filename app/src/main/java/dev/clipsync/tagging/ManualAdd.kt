package dev.clipsync.tagging

import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.ItemLock
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.status.UploadScheduler

class ManualAdd(
    private val taggedItemDao: TaggedItemDao,
    private val exclusionDao: ExclusionDao,
    private val scheduler: UploadScheduler,
) {
    suspend fun add(items: List<MediaItem>, target: ProjectName): Int {
        if (items.isEmpty()) return 0
        var inserted = 0
        ItemLock.withLock {
            for (media in items) {
                exclusionDao.delete(media.mediaStoreId)
                if (taggedItemDao.insertIgnore(queuedItem(media, target.value, null)) != -1L) inserted++
            }
        }
        scheduler.syncNow()
        return inserted
    }
}
