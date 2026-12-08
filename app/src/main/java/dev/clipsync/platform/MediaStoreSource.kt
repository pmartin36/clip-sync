package dev.clipsync.platform

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.MediaSource
import dev.clipsync.upload.SourceDetails
import dev.clipsync.upload.SourceReader
import java.io.FileNotFoundException
import java.io.InputStream

/** Blocking ContentResolver adapter; callers run it off the main thread. */
class MediaStoreSource(private val resolver: ContentResolver) : MediaSource, SourceReader {
    override fun query(fromMillis: Long, toMillis: Long, includePhotos: Boolean): List<MediaItem> =
        MediaStoreQuery.oldestFirst(MediaStoreQuery.rangeQueries(fromMillis, toMillis, includePhotos).map(::run))

    fun gallery(filter: GalleryFilter, limit: Int? = null): List<MediaItem> =
        MediaStoreQuery.newestFirst(MediaStoreQuery.galleryQueries(filter, limit).map(::run), limit)

    override fun all(includeVideos: Boolean, includePhotos: Boolean): List<MediaItem> =
        GalleryFilter.of(includeVideos, includePhotos)?.let { gallery(it) } ?: emptyList()

    override fun size(uri: String): Long {
        val parsed = Uri.parse(uri)
        val stat = try {
            resolver.openFileDescriptor(parsed, "r")?.use { it.statSize }
        } catch (_: FileNotFoundException) {
            null
        }
        if (stat != null && stat >= 0) return stat
        return queryItem(parsed) { c -> if (c.isNull(0)) null else c.getLong(0) } ?: throw FileNotFoundException(uri)
    }

    override fun isPending(uri: String): Boolean =
        queryItem(Uri.parse(uri)) { c -> c.getInt(1) == 1 } ?: throw FileNotFoundException(uri)

    override fun details(uri: String): SourceDetails =
        queryItem(Uri.parse(uri)) { c -> SourceDetails(c.getString(2), if (c.isNull(3)) null else c.getLong(3)) }
            ?: throw FileNotFoundException(uri)

    override fun open(uri: String, offset: Long): InputStream {
        val stream = resolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        try {
            return MediaStoreQuery.skipTo(stream, offset)
        } catch (e: Throwable) {
            stream.close()
            throw e
        }
    }

    private fun <T> queryItem(uri: Uri, read: (android.database.Cursor) -> T?): T? {
        val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
        return resolver.query(uri, MediaStoreQuery.ITEM_PROJECTION.toTypedArray(), args, null)?.use { c ->
            if (c.moveToFirst()) read(c) else null
        }
    }

    private fun run(spec: MediaQuerySpec): List<MediaItem> {
        val args = Bundle().apply {
            spec.selection?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, spec.selectionArgs.toTypedArray())
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, spec.sortOrder)
            spec.limit?.let { putInt(ContentResolver.QUERY_ARG_LIMIT, it) }
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val out = ArrayList<MediaItem>()
        resolver.query(MediaStoreQuery.collectionUri(spec.kind), spec.projection.toTypedArray(), args, null)?.use { c ->
            while (c.moveToNext()) MediaStoreQuery.mapRow(c, spec.kind)?.let(out::add)
        }
        return out
    }
}
