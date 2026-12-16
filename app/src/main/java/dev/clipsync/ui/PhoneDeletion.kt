package dev.clipsync.ui

import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFile
import dev.clipsync.sftp.RemotePaths

/** A phone delete ready to hand to Android: the items and their MediaStore content URIs, in the same order. */
data class PhoneDeleteRequest(val itemIds: List<Long>, val contentUris: List<String>)

object PhoneDeletion {
    /**
     * The only rule for which phone copies may be deleted: uploaded (DONE), still on the phone, and present in
     * [remote] under the same name at exactly the local size.
     */
    fun eligible(items: List<TaggedItem>, remote: List<RemoteFile>): List<TaggedItem> {
        val sizes = remote.filterNot { RemotePaths.isPart(it.name) }.associate { it.name to it.size }
        return items.filter { it.state == ItemState.DONE && !it.phoneDeleted && sizes[it.displayName] == it.sizeBytes }
    }

    fun request(items: List<TaggedItem>): PhoneDeleteRequest = PhoneDeleteRequest(items.map { it.id }, items.map { it.contentUri })
}
