package dev.clipsync.platform

import android.database.MatrixCursor
import android.provider.MediaStore
import dev.clipsync.tagging.MediaItem
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaStoreQueryTest {
    private fun item(id: Long, date: Long) = MediaItem(id, "u$id", "n$id", 1, date, "video/mp4", null, false)

    @Test fun secondsToMillisMultipliesByThousand() =
        assertEquals(1796430895000L, MediaStoreQuery.secondsToMillis(1796430895))

    @Test fun lowerBoundIsCeiling() {
        assertEquals(10L, MediaStoreQuery.lowerBoundSeconds(10_000))
        assertEquals(11L, MediaStoreQuery.lowerBoundSeconds(10_001))
        assertEquals(11L, MediaStoreQuery.lowerBoundSeconds(10_999))
    }

    @Test fun upperBoundIsFloor() {
        assertEquals(10L, MediaStoreQuery.upperBoundSeconds(10_999))
        assertEquals(11L, MediaStoreQuery.upperBoundSeconds(11_000))
    }

    @Test fun rangeQueriesVideoOnly() {
        val s = MediaStoreQuery.rangeQueries(10_000, 20_000, false).single()
        assertEquals(MediaKind.VIDEO, s.kind)
        assertEquals("date_added >= ? AND date_added <= ?", s.selection)
        assertEquals(listOf("10", "20"), s.selectionArgs)
        assertEquals("date_added ASC, _id ASC", s.sortOrder)
        assertNull(s.limit)
        assertTrue("duration" in s.projection && "is_pending" in s.projection)
    }

    @Test fun rangeQueriesWithPhotosAddsImageAfterVideo() {
        val l = MediaStoreQuery.rangeQueries(10_000, 20_000, true)
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.IMAGE), l.map { it.kind })
        assertEquals(l[0].selection, l[1].selection)
        assertEquals(l[0].selectionArgs, l[1].selectionArgs)
        assertFalse("duration" in l[1].projection)
    }

    @Test fun rangeWithoutWholeSecondIsEmpty() =
        assertTrue(MediaStoreQuery.rangeQueries(10_500, 10_900, true).isEmpty())

    @Test fun galleryQueriesPerFilter() {
        assertEquals(listOf(MediaKind.VIDEO), MediaStoreQuery.galleryQueries(GalleryFilter.VIDEOS, null).map { it.kind })
        assertEquals(listOf(MediaKind.IMAGE), MediaStoreQuery.galleryQueries(GalleryFilter.PHOTOS, null).map { it.kind })
        val both = MediaStoreQuery.galleryQueries(GalleryFilter.BOTH, null)
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.IMAGE), both.map { it.kind })
        both.forEach {
            assertEquals("date_added DESC, _id DESC", it.sortOrder)
            assertNull(it.selection)
            assertTrue(it.selectionArgs.isEmpty())
        }
    }

    @Test fun galleryQueryCarriesLimit() =
        assertEquals(10, MediaStoreQuery.galleryQueries(GalleryFilter.VIDEOS, 10).single().limit)

    @Test fun newestFirstMergesWithIdTiebreakAndLimit() {
        val a = listOf(item(5, 300), item(1, 100))
        val b = listOf(item(7, 300), item(3, 200))
        assertEquals(listOf(7L, 5L, 3L, 1L), MediaStoreQuery.newestFirst(listOf(a, b), null).map { it.mediaStoreId })
        assertEquals(listOf(7L, 5L, 3L), MediaStoreQuery.newestFirst(listOf(a, b), 3).map { it.mediaStoreId })
    }

    @Test fun oldestFirstMergesAscending() {
        val a = listOf(item(5, 300), item(1, 100))
        val b = listOf(item(7, 300), item(3, 200))
        assertEquals(listOf(1L, 3L, 5L, 7L), MediaStoreQuery.oldestFirst(listOf(a, b)).map { it.mediaStoreId })
    }

    @Test fun triggerUris() {
        val video = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        assertEquals(listOf(video), MediaStoreQuery.triggerUris(false))
        assertEquals("content://media/external/video/media", MediaStoreQuery.triggerUris(false).single().toString())
        assertEquals(listOf(video, MediaStore.Images.Media.EXTERNAL_CONTENT_URI), MediaStoreQuery.triggerUris(true))
    }

    private fun videoCursor(pending: Int) = MatrixCursor(
        arrayOf("_id", "_display_name", "_size", "date_added", "mime_type", "duration", "is_pending"),
    ).apply { addRow(arrayOf<Any>(1407L, "a.mp4", 52311228L, 1796430895L, "video/mp4", 29980L, pending)); moveToFirst() }

    @Test fun mapRowVideoPending() = assertEquals(
        MediaItem(1407, "content://media/external/video/media/1407", "a.mp4", 52311228, 1796430895000, "video/mp4", 29980, true),
        MediaStoreQuery.mapRow(videoCursor(1), MediaKind.VIDEO),
    )

    @Test fun mapRowVideoNotPending() =
        assertFalse(MediaStoreQuery.mapRow(videoCursor(0), MediaKind.VIDEO)!!.isPending)

    private fun imageCursor(name: String?, size: Long?, mime: String?) = MatrixCursor(
        arrayOf("_id", "_display_name", "_size", "date_added", "mime_type", "is_pending"),
    ).apply { addRow(arrayOf<Any?>(9L, name, size, 100L, mime, 0)); moveToFirst() }

    @Test fun mapRowImageHasNoDuration() {
        val m = MediaStoreQuery.mapRow(imageCursor("p.jpg", 5L, "image/jpeg"), MediaKind.IMAGE)!!
        assertNull(m.durationMs)
        assertEquals("content://media/external/images/media/9", m.contentUri)
    }

    @Test fun mapRowNullMimeDefaultsByKind() {
        assertEquals("image/*", MediaStoreQuery.mapRow(imageCursor("p", 5L, null), MediaKind.IMAGE)!!.mimeType)
        assertEquals("video/*", MediaStoreQuery.mapRow(imageCursor("p", 5L, null), MediaKind.VIDEO)!!.mimeType)
    }

    @Test fun mapRowNullSizeIsZero() =
        assertEquals(0L, MediaStoreQuery.mapRow(imageCursor("p", null, "image/png"), MediaKind.IMAGE)!!.sizeBytes)

    @Test fun mapRowNullNameIsNull() =
        assertNull(MediaStoreQuery.mapRow(imageCursor(null, 5L, "image/png"), MediaKind.IMAGE))

    private val bytes = ByteArray(10_000) { (it * 31).toByte() }

    @Test fun skipToYieldsRemainder() {
        for (n in listOf(0, 1, 4096, 9_999, 10_000)) {
            val got = MediaStoreQuery.skipTo(ByteArrayInputStream(bytes), n.toLong()).readBytes()
            assertArrayEquals("offset $n", bytes.copyOfRange(n, bytes.size), got)
        }
    }

    @Test fun skipToPastEndThrowsEof() {
        try {
            MediaStoreQuery.skipTo(ByteArrayInputStream(bytes), 10_001)
            fail("expected EOFException")
        } catch (_: EOFException) {
        }
    }

    @Test fun skipToHandlesZeroSkip() {
        val stubborn: InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun skip(n: Long): Long = 0
        }
        assertArrayEquals(bytes.copyOfRange(777, bytes.size), MediaStoreQuery.skipTo(stubborn, 777).readBytes())
    }

    @Test fun dumpLineFormat() {
        val i = MediaItem(1407, "content://media/external/video/media/1407", "a.mp4", 52311228, 1796430895000, "video/mp4", null, false)
        assertEquals(
            "mediaStoreId=1407 name=a.mp4 dateAddedMillis=1796430895000 size=52311228 isPending=false",
            dev.clipsync.debug.DebugMediaDumpReceiver.line(i),
        )
    }

    @Test fun galleryFilterOfMapsAllFlagPairs() {
        assertEquals(GalleryFilter.VIDEOS, GalleryFilter.of(true, false))
        assertEquals(GalleryFilter.PHOTOS, GalleryFilter.of(false, true))
        assertEquals(GalleryFilter.BOTH, GalleryFilter.of(true, true))
        assertNull(GalleryFilter.of(false, false))
    }

    private fun providerSource(vararg videos: FakeRow, images: List<FakeRow> = emptyList()): Pair<MediaStoreSource, FakeMediaStoreProvider> {
        val provider = Robolectric.setupContentProvider(FakeMediaStoreProvider::class.java, MediaStore.AUTHORITY)
        provider.videos = videos.toList()
        provider.images = images
        val resolver = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
        return MediaStoreSource(resolver) to provider
    }

    private val v1 = FakeRow(1, "v1.mp4", 100, "video/mp4", 5000)
    private val v2 = FakeRow(2, "v2.mp4", 200, "video/mp4", 6000)
    private val i1 = FakeRow(3, "i1.jpg", 300, "image/jpeg", null)
    private val i2 = FakeRow(4, "i2.jpg", 150, "image/jpeg", null)

    @Test fun allVideosOnlyQueriesOnlyVideoCollection() {
        val (source, provider) = providerSource(v1, v2, images = listOf(i1))
        assertEquals(listOf(2L, 1L), source.all(true, false).map { it.mediaStoreId })
        assertTrue(provider.queried.all { "video" in it })
    }

    @Test fun allPhotosOnlyQueriesOnlyImagesCollection() {
        val (source, provider) = providerSource(v1, images = listOf(i1, i2))
        assertEquals(listOf(3L, 4L), source.all(false, true).map { it.mediaStoreId })
        assertTrue(provider.queried.all { "images" in it })
    }

    @Test fun allBothMergesNewestFirst() {
        val (source, _) = providerSource(v1, v2, images = listOf(i1, i2))
        assertEquals(listOf(3L, 2L, 4L, 1L), source.all(true, true).map { it.mediaStoreId })
    }

    @Test fun allBreaksEqualDatesOnHigherId() {
        val (source, _) = providerSource(FakeRow(5, "a.mp4", 200, "video/mp4", 1), images = listOf(FakeRow(6, "b.jpg", 200, "image/jpeg", null)))
        assertEquals(listOf(6L, 5L), source.all(true, true).map { it.mediaStoreId })
    }

    @Test fun allNeitherKindReturnsEmptyAndQueriesNothing() {
        val (source, provider) = providerSource(v1, images = listOf(i1))
        assertEquals(emptyList<MediaItem>(), source.all(false, false))
        assertEquals(emptyList<String>(), provider.queried)
    }
}

data class FakeRow(val id: Long, val name: String, val dateSeconds: Long, val mime: String, val durationMs: Long?)

class FakeMediaStoreProvider : android.content.ContentProvider() {
    @Volatile var videos: List<FakeRow> = emptyList()
    @Volatile var images: List<FakeRow> = emptyList()
    val queried = java.util.concurrent.CopyOnWriteArrayList<String>()

    override fun onCreate() = true

    override fun query(
        uri: android.net.Uri, projection: Array<String>?, queryArgs: android.os.Bundle?,
        cancellationSignal: android.os.CancellationSignal?,
    ): android.database.Cursor {
        queried.add(uri.toString())
        val rows = if ("video" in uri.toString()) videos else images
        val cols = projection ?: arrayOf("_id", "_display_name", "_size", "date_added", "mime_type", "is_pending", "duration")
        val cursor = MatrixCursor(cols)
        for (r in rows) {
            cursor.addRow(cols.map<String, Any?> {
                when (it) {
                    "_id" -> r.id
                    "_display_name" -> r.name
                    "_size" -> 10L
                    "date_added" -> r.dateSeconds
                    "mime_type" -> r.mime
                    "is_pending" -> 0
                    "duration" -> r.durationMs
                    else -> null
                }
            }.toTypedArray())
        }
        return cursor
    }

    override fun query(uri: android.net.Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) =
        query(uri, projection, null, null)
    override fun getType(uri: android.net.Uri): String? = null
    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
    override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
