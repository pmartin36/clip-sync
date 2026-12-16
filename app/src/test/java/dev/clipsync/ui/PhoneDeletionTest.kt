package dev.clipsync.ui

import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFile
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneDeletionTest {
    private fun item(id: Long, name: String, size: Long, state: ItemState = ItemState.DONE, gone: Boolean = false) = TaggedItem(
        id = id, mediaStoreId = id, contentUri = "content://media/$id", displayName = name, sizeBytes = size,
        dateAddedMillis = id, mimeType = "video/mp4", durationMs = null, project = "ep3", sessionId = null,
        state = state, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null, phoneDeleted = gone,
    )

    private fun eligibleIds(items: List<TaggedItem>, vararg remote: RemoteFile) =
        PhoneDeletion.eligible(items, remote.toList()).map { it.id }

    @Test fun doneWithSameNameAndSizeIsEligible() = assertEquals(listOf(1L), eligibleIds(listOf(item(1, "a.mp4", 100)), RemoteFile("a.mp4", 100, 0)))
    @Test fun sizeMismatchIsNot() = assertEquals(emptyList<Long>(), eligibleIds(listOf(item(1, "a.mp4", 100)), RemoteFile("a.mp4", 101, 0)))
    @Test fun missingRemoteIsNot() = assertEquals(emptyList<Long>(), eligibleIds(listOf(item(1, "a.mp4", 100)), RemoteFile("b.mp4", 100, 0)))
    @Test fun partFileDoesNotCount() =
        assertEquals(emptyList<Long>(), eligibleIds(listOf(item(1, "a.mp4.part", 100)), RemoteFile("a.mp4.part", 100, 0)))
    @Test fun notDoneIsNot() = ItemState.entries.filter { it != ItemState.DONE }.forEach { s ->
        assertEquals(s.name, emptyList<Long>(), eligibleIds(listOf(item(1, "a.mp4", 100, s)), RemoteFile("a.mp4", 100, 0)))
    }
    @Test fun alreadyDeletedIsNot() =
        assertEquals(emptyList<Long>(), eligibleIds(listOf(item(1, "a.mp4", 100, gone = true)), RemoteFile("a.mp4", 100, 0)))
    @Test fun requestKeepsIdsAndUrisInOrder() = assertEquals(
        PhoneDeleteRequest(listOf(2L, 1L), listOf("content://media/2", "content://media/1")),
        PhoneDeletion.request(listOf(item(2, "b", 1), item(1, "a", 1))),
    )
}
