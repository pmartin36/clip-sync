package dev.clipsync.platform

import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThumbnailsTest {
    @Test fun requestSizeIs384Square() = assertEquals(Size(384, 384), Thumbnails.REQUEST_SIZE)

    @Test fun loadPassesUriAndRequestSizeAndReturnsBitmap() = runBlocking {
        val bmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        var seenUri: Uri? = null
        var seenSize: Size? = null
        val t = Thumbnails { u, s -> seenUri = u; seenSize = s; bmp }
        assertSame(bmp, t.load("content://media/external/video/media/1"))
        assertEquals(Uri.parse("content://media/external/video/media/1"), seenUri)
        assertEquals(Thumbnails.REQUEST_SIZE, seenSize)
    }

    @Test fun missingItemYieldsNull() = runBlocking {
        val t = Thumbnails { _, _ -> throw FileNotFoundException("gone") }
        assertNull(t.load("content://media/external/video/media/2"))
    }
}
