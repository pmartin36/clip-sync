package dev.clipsync.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [Session::class, TaggedItem::class, Exclusion::class, ProjectCacheEntry::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class ClipSyncDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun taggedItemDao(): TaggedItemDao
    abstract fun exclusionDao(): ExclusionDao
    abstract fun projectCacheDao(): ProjectCacheDao
}
