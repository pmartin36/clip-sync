package dev.clipsync.platform

import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import dev.clipsync.data.db.TaggedItem

/** Deleting the phone's own copies of clips through MediaStore. */
object PhoneMedia {
    /** Android's delete request for [uris]; it asks the user unless the app holds media management access. */
    fun deleteRequest(resolver: ContentResolver, uris: List<String>): IntentSender =
        MediaStore.createDeleteRequest(resolver, uris.map(Uri::parse)).intentSender

    /** False only when MediaStore has no row for [uri]; an unreadable row counts as present. */
    fun exists(resolver: ContentResolver, uri: String): Boolean = try {
        resolver.query(Uri.parse(uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: true
    } catch (e: SecurityException) {
        true
    }

    /**
     * Ids of [items] that MediaStore no longer has. A clip of a media type the app can't fully read
     * ([canRead] false for its MIME type) is never reported, since an unreadable row looks missing.
     */
    fun gone(resolver: ContentResolver, items: List<TaggedItem>, canRead: (mimeType: String) -> Boolean): List<Long> =
        items.filter { canRead(it.mimeType) && !exists(resolver, it.contentUri) }.map { it.id }

    fun canDeleteWithoutAsking(context: Context): Boolean = MediaStore.canManageMedia(context)
}
