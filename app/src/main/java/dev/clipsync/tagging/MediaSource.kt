package dev.clipsync.tagging

data class MediaItem(
    val mediaStoreId: Long, val contentUri: String, val displayName: String, val sizeBytes: Long,
    val dateAddedMillis: Long, val mimeType: String, val durationMs: Long?, val isPending: Boolean,
)

interface MediaSource {
    /** Items with fromMillis <= dateAddedMillis <= toMillis (both inclusive); videos always, images only when includePhotos. */
    fun query(fromMillis: Long, toMillis: Long, includePhotos: Boolean): List<MediaItem>
    /** Every item of the enabled kinds, newest first (dateAddedMillis desc, mediaStoreId desc); empty when both flags are false. */
    fun all(includeVideos: Boolean, includePhotos: Boolean): List<MediaItem>
}
