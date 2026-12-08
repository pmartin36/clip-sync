package dev.clipsync.platform

import android.content.ContentUris
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import dev.clipsync.tagging.MediaItem
import java.io.EOFException
import java.io.InputStream

enum class MediaKind { VIDEO, IMAGE }

enum class GalleryFilter(val kinds: List<MediaKind>) {
    VIDEOS(listOf(MediaKind.VIDEO)), PHOTOS(listOf(MediaKind.IMAGE)), BOTH(listOf(MediaKind.VIDEO, MediaKind.IMAGE));

    companion object {
        fun of(includeVideos: Boolean, includePhotos: Boolean): GalleryFilter? = when {
            includeVideos && includePhotos -> BOTH
            includeVideos -> VIDEOS
            includePhotos -> PHOTOS
            else -> null
        }
    }
}

data class MediaQuerySpec(
    val kind: MediaKind,
    val projection: List<String>,
    val selection: String?,
    val selectionArgs: List<String>,
    val sortOrder: String,
    val limit: Int?,
)

object MediaStoreQuery {
    const val MILLIS_PER_SECOND = 1000L

    private const val RANGE_SELECTION = "${MediaStore.MediaColumns.DATE_ADDED} >= ? AND ${MediaStore.MediaColumns.DATE_ADDED} <= ?"
    private const val RANGE_SORT = "${MediaStore.MediaColumns.DATE_ADDED} ASC, ${MediaStore.MediaColumns._ID} ASC"
    private const val GALLERY_SORT = "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC"

    fun secondsToMillis(seconds: Long): Long = seconds * MILLIS_PER_SECOND

    fun lowerBoundSeconds(fromMillis: Long): Long = -Math.floorDiv(-fromMillis, MILLIS_PER_SECOND)

    fun upperBoundSeconds(toMillis: Long): Long = Math.floorDiv(toMillis, MILLIS_PER_SECOND)

    fun projection(kind: MediaKind): List<String> {
        val common = listOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val pending = MediaStore.MediaColumns.IS_PENDING
        return if (kind == MediaKind.VIDEO) common + MediaStore.MediaColumns.DURATION + pending else common + pending
    }

    fun rangeQueries(fromMillis: Long, toMillis: Long, includePhotos: Boolean): List<MediaQuerySpec> {
        val lower = lowerBoundSeconds(fromMillis)
        val upper = upperBoundSeconds(toMillis)
        if (lower > upper) return emptyList()
        val kinds = if (includePhotos) listOf(MediaKind.VIDEO, MediaKind.IMAGE) else listOf(MediaKind.VIDEO)
        return kinds.map {
            MediaQuerySpec(it, projection(it), RANGE_SELECTION, listOf(lower.toString(), upper.toString()), RANGE_SORT, null)
        }
    }

    fun galleryQueries(filter: GalleryFilter, limit: Int?): List<MediaQuerySpec> =
        filter.kinds.map { MediaQuerySpec(it, projection(it), null, emptyList(), GALLERY_SORT, limit) }

    val ITEM_PROJECTION: List<String> = listOf(
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.IS_PENDING,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.DURATION,
    )

    fun collectionUri(kind: MediaKind): Uri = when (kind) {
        MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        MediaKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    fun triggerUris(tagPhotos: Boolean): List<Uri> =
        if (tagPhotos) listOf(collectionUri(MediaKind.VIDEO), collectionUri(MediaKind.IMAGE))
        else listOf(collectionUri(MediaKind.VIDEO))

    fun mapRow(cursor: Cursor, kind: MediaKind): MediaItem? {
        val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)) ?: return null
        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
        val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val durationIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
        val defaultMime = if (kind == MediaKind.VIDEO) "video/*" else "image/*"
        return MediaItem(
            mediaStoreId = id,
            contentUri = ContentUris.withAppendedId(collectionUri(kind), id).toString(),
            displayName = name,
            sizeBytes = if (cursor.isNull(sizeIdx)) 0 else cursor.getLong(sizeIdx),
            dateAddedMillis = secondsToMillis(cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED))),
            mimeType = cursor.getString(mimeIdx) ?: defaultMime,
            durationMs = if (durationIdx < 0 || cursor.isNull(durationIdx)) null else cursor.getLong(durationIdx),
            isPending = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_PENDING)) == 1,
        )
    }

    fun oldestFirst(lists: List<List<MediaItem>>): List<MediaItem> =
        lists.flatten().sortedWith(compareBy<MediaItem> { it.dateAddedMillis }.thenBy { it.mediaStoreId })

    fun newestFirst(lists: List<List<MediaItem>>, limit: Int?): List<MediaItem> {
        val sorted = lists.flatten()
            .sortedWith(compareByDescending<MediaItem> { it.dateAddedMillis }.thenByDescending { it.mediaStoreId })
        return if (limit != null) sorted.take(limit) else sorted
    }

    fun skipTo(input: InputStream, offset: Long): InputStream {
        var remaining = offset
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (input.read() < 0) throw EOFException("stream ended $remaining bytes before offset $offset")
                remaining--
            }
        }
        return input
    }
}
