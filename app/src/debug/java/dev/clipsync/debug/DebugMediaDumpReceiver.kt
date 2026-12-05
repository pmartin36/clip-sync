package dev.clipsync.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.clipsync.ClipSyncApp
import dev.clipsync.platform.GalleryFilter
import dev.clipsync.platform.MediaStoreSource
import dev.clipsync.tagging.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DebugMediaDumpReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "dev.clipsync.debug.DUMP_MEDIA"
        const val TAG = "ClipSyncDebug"
        const val COUNT = 10
        fun line(item: MediaItem): String =
            "mediaStoreId=${item.mediaStoreId} name=${item.displayName} dateAddedMillis=${item.dateAddedMillis} size=${item.sizeBytes} isPending=${item.isPending}"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        ClipSyncApp.appScope.launch(Dispatchers.IO) {
            try {
                MediaStoreSource(context.applicationContext.contentResolver)
                    .gallery(GalleryFilter.VIDEOS, COUNT)
                    .forEach { Log.i(TAG, line(it)) }
            } catch (e: Exception) {
                Log.w(TAG, "dump failed: $e")
            } finally {
                result.finish()
            }
        }
    }
}
