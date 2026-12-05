package dev.clipsync.platform

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun interface ThumbnailLoader { fun load(uri: Uri, size: Size): Bitmap }

class Thumbnails(private val loader: ThumbnailLoader) {
    companion object {
        val REQUEST_SIZE: Size = Size(384, 384)
        fun forResolver(resolver: ContentResolver): Thumbnails = Thumbnails { u, s -> resolver.loadThumbnail(u, s, null) }
    }

    suspend fun load(uri: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            loader.load(Uri.parse(uri), REQUEST_SIZE)
        } catch (_: IOException) {
            null
        }
    }
}
