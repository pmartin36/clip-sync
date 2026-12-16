package dev.clipsync.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.MapColumn
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val PENDING_WHERE =
    "(state IN ('QUEUED','UPLOADING') OR (state = 'FAILED' AND attempts < $MAX_ATTEMPTS))"
private const val FAILED_FINAL_WHERE = "(state = 'FAILED' AND attempts >= $MAX_ATTEMPTS)"

@Dao
interface SessionDao {
    @Insert suspend fun insert(s: Session): Long

    @Query("UPDATE Session SET endedAt = :endedAt WHERE id = :id")
    suspend fun close(id: Long, endedAt: Long)

    @Query("SELECT * FROM Session WHERE endedAt IS NULL ORDER BY startedAt DESC, id DESC LIMIT 1")
    suspend fun active(): Session?

    @Query("SELECT * FROM Session WHERE endedAt IS NULL ORDER BY startedAt DESC, id DESC LIMIT 1")
    fun activeFlow(): Flow<Session?>

    @Query("SELECT * FROM Session WHERE project = :project ORDER BY startedAt, id")
    suspend fun byProject(project: String): List<Session>

    @Query("SELECT * FROM Session ORDER BY startedAt, id")
    suspend fun all(): List<Session>
}

@Dao
interface TaggedItemDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIgnore(i: TaggedItem): Long

    @Query("SELECT * FROM TaggedItem WHERE id = :id")
    suspend fun byId(id: Long): TaggedItem?

    @Query("SELECT * FROM TaggedItem WHERE mediaStoreId = :id")
    suspend fun byMediaStoreId(id: Long): TaggedItem?

    @Query("SELECT * FROM TaggedItem WHERE mediaStoreId IN (:ids)")
    suspend fun byMediaStoreIds(ids: List<Long>): List<TaggedItem>

    @Query("SELECT * FROM TaggedItem WHERE project = :project ORDER BY dateAddedMillis DESC, id DESC")
    fun byProject(project: String): Flow<List<TaggedItem>>

    @Query("SELECT * FROM TaggedItem WHERE state = 'QUEUED' ORDER BY dateAddedMillis, id LIMIT 1")
    suspend fun nextQueued(): TaggedItem?

    @Query("SELECT * FROM TaggedItem WHERE state = 'QUEUED' ORDER BY dateAddedMillis, id")
    suspend fun queuedOldestFirst(): List<TaggedItem>

    /** Marks uploaded items whose phone copy was deleted; items that are not DONE are left alone. */
    @Query("UPDATE TaggedItem SET phoneDeleted = 1 WHERE id IN (:ids) AND state = 'DONE'")
    suspend fun markPhoneDeleted(ids: List<Long>)

    @Query("UPDATE TaggedItem SET state = 'QUEUED' WHERE state = 'UPLOADING'")
    suspend fun resetUploadingToQueued(): Int

    @Query("SELECT * FROM TaggedItem ORDER BY dateAddedMillis DESC, id DESC LIMIT 1")
    suspend fun newest(): TaggedItem?

    @Query("SELECT * FROM TaggedItem WHERE state = 'QUEUED' ORDER BY dateAddedMillis DESC, id DESC LIMIT 1")
    suspend fun newestQueued(): TaggedItem?

    @Query("SELECT COUNT(*) FROM TaggedItem WHERE sessionId = :sessionId")
    fun countInSession(sessionId: Long): Flow<Int>

    @Query("SELECT MAX(dateAddedMillis) FROM TaggedItem WHERE sessionId = :sessionId")
    suspend fun lastTagMillisInSession(sessionId: Long): Long?

    @Query("UPDATE TaggedItem SET state = :state WHERE id = :id")
    suspend fun updateState(id: Long, state: ItemState)

    @Query("UPDATE TaggedItem SET bytesUploaded = :bytesUploaded WHERE id = :id")
    suspend fun updateProgress(id: Long, bytesUploaded: Long)

    @Query("SELECT COUNT(*) FROM TaggedItem WHERE project = :project AND state = 'DONE'")
    fun countDoneInProject(project: String): Flow<Int>

    @Query("UPDATE TaggedItem SET sizeBytes = :sizeBytes WHERE id = :id")
    suspend fun updateSize(id: Long, sizeBytes: Long)

    @Query("UPDATE TaggedItem SET displayName = :displayName, durationMs = :durationMs, sourcePending = 0 WHERE id = :id")
    suspend fun markSourceFinished(id: Long, displayName: String, durationMs: Long?)

    @Query(
        "UPDATE TaggedItem SET attempts = :attempts, lastError = :lastError, " +
            "state = CASE WHEN :attempts >= $MAX_ATTEMPTS THEN 'FAILED' ELSE 'QUEUED' END WHERE id = :id",
    )
    suspend fun markFailedAttempt(id: Long, attempts: Int, lastError: String)

    @Query("UPDATE TaggedItem SET state = 'DONE', uploadedAt = :uploadedAt, routeUsed = :routeUsed WHERE id = :id")
    suspend fun markDone(id: Long, uploadedAt: Long, routeUsed: String)

    @Query("UPDATE TaggedItem SET attempts = 0, state = 'QUEUED', lastError = NULL WHERE id = :id")
    suspend fun resetAttempts(id: Long)

    @Query("DELETE FROM TaggedItem WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT state, COUNT(*) AS n FROM TaggedItem GROUP BY state")
    fun countByState(): Flow<Map<@MapColumn(columnName = "state") ItemState, @MapColumn(columnName = "n") Int>>

    @Query("SELECT COUNT(*) FROM TaggedItem WHERE $PENDING_WHERE")
    fun countPending(): Flow<Int>

    @Query("SELECT COUNT(*) FROM TaggedItem WHERE $FAILED_FINAL_WHERE")
    fun countFailedFinal(): Flow<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM TaggedItem WHERE $PENDING_WHERE)")
    suspend fun hasPending(): Boolean
}

@Dao
interface ExclusionDao {
    @Query("INSERT OR IGNORE INTO Exclusion (mediaStoreId) VALUES (:mediaStoreId)")
    suspend fun insert(mediaStoreId: Long)

    @Query("DELETE FROM Exclusion WHERE mediaStoreId = :mediaStoreId")
    suspend fun delete(mediaStoreId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM Exclusion WHERE mediaStoreId = :mediaStoreId)")
    suspend fun contains(mediaStoreId: Long): Boolean

    @Query("SELECT mediaStoreId FROM Exclusion")
    suspend fun all(): List<Long>
}

@Dao
abstract class ProjectCacheDao {
    @Upsert protected abstract suspend fun upsertAll(list: List<ProjectCacheEntry>)

    @Query("DELETE FROM ProjectCacheEntry WHERE pendingCreate = 0 AND name NOT IN (:names)")
    protected abstract suspend fun deleteAbsentNotPending(names: List<String>)

    @Transaction
    open suspend fun replaceAll(list: List<ProjectCacheEntry>) {
        upsertAll(list.map { it.copy(pendingCreate = false) })
        deleteAbsentNotPending(list.map { it.name })
    }

    @Upsert abstract suspend fun upsert(e: ProjectCacheEntry)

    @Query("SELECT * FROM ProjectCacheEntry ORDER BY lastModified DESC, name")
    abstract fun all(): Flow<List<ProjectCacheEntry>>
}
