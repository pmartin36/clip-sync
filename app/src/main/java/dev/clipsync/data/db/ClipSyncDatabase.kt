package dev.clipsync.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [Session::class, TaggedItem::class, Exclusion::class, ProjectCacheEntry::class],
    version = 1,
    exportSchema = true,
)
abstract class ClipSyncDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun taggedItemDao(): TaggedItemDao
    abstract fun exclusionDao(): ExclusionDao
    abstract fun projectCacheDao(): ProjectCacheDao
}
