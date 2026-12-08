package dev.clipsync.tagging

import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem

/** Inclusive range over dateAddedMillis; empty when fromMillis > toMillis. */
data class TagWindow(val fromMillis: Long, val toMillis: Long) {
    val isEmpty: Boolean get() = fromMillis > toMillis
    operator fun contains(dateAddedMillis: Long): Boolean = dateAddedMillis in fromMillis..toMillis
}

object TagRule {
    /** Start of the wall-clock second containing [millis]. */
    fun floorToSecond(millis: Long): Long = Math.floorDiv(millis, 1000L) * 1000L

    /**
     * Window of [session] over whole-second DATE_ADDED values. The second containing startedAt belongs to
     * the session; the second containing a boundary (endedAt, or the auto-off deadline of an open session)
     * belongs to whatever follows. Closed: ignores [now] and [deadline].
     */
    fun window(session: Session, now: Long, deadline: Long?): TagWindow {
        val from = floorToSecond(session.startedAt)
        val to = session.endedAt?.let { floorToSecond(it) - 1 }
            ?: minOf(now, deadline?.let { floorToSecond(it) - 1 } ?: now)
        return TagWindow(from, to)
    }

    fun isVideo(mimeType: String): Boolean = mimeType.startsWith("video/", ignoreCase = true)

    fun isPhoto(mimeType: String): Boolean = mimeType.startsWith("image/", ignoreCase = true)

    /** Video, or photo when [tagPhotos]; and mediaStoreId not in [excluded]. */
    fun accepts(item: MediaItem, tagPhotos: Boolean, excluded: Set<Long>): Boolean =
        item.mediaStoreId !in excluded &&
            (isVideo(item.mimeType) || (tagPhotos && isPhoto(item.mimeType)))
}

/** QUEUED row, bytesUploaded 0, attempts 0, lastError/uploadedAt/routeUsed null; other fields copied from [media]. */
fun queuedItem(media: MediaItem, project: String, sessionId: Long?): TaggedItem = TaggedItem(
    mediaStoreId = media.mediaStoreId,
    contentUri = media.contentUri,
    displayName = media.displayName,
    sizeBytes = media.sizeBytes,
    dateAddedMillis = media.dateAddedMillis,
    mimeType = media.mimeType,
    durationMs = media.durationMs,
    sourcePending = media.isPending,
    project = project,
    sessionId = sessionId,
    state = ItemState.QUEUED,
    bytesUploaded = 0,
    attempts = 0,
    lastError = null,
    uploadedAt = null,
    routeUsed = null,
)
