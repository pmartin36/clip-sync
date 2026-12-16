package dev.clipsync.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

const val MAX_ATTEMPTS = 5

@Entity
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val project: String,
    val startedAt: Long,
    val endedAt: Long?,
)

enum class ItemState { QUEUED, UPLOADING, DONE, FAILED }

@Entity(indices = [Index(value = ["mediaStoreId"], unique = true)])
data class TaggedItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaStoreId: Long,
    val contentUri: String,
    val displayName: String,
    val sizeBytes: Long,
    val dateAddedMillis: Long,
    val mimeType: String,
    val durationMs: Long?,
    val project: String,
    val sessionId: Long?,
    val state: ItemState,
    val bytesUploaded: Long,
    val attempts: Int,
    val lastError: String?,
    val uploadedAt: Long?,
    val routeUsed: String?,
    @ColumnInfo(defaultValue = "0") val sourcePending: Boolean = false,
    @ColumnInfo(defaultValue = "0") val phoneDeleted: Boolean = false,
)

@Entity
data class Exclusion(@PrimaryKey val mediaStoreId: Long)

@Entity
data class ProjectCacheEntry(
    @PrimaryKey val name: String,
    val fileCount: Int,
    val lastModified: Long,
    val refreshedAt: Long,
    val pendingCreate: Boolean,
)
