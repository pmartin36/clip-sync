package dev.clipsync.ui

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Settings
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFile
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ColorToken
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.StatusText
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import dev.clipsync.ui.format.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LibraryModelTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = ZonedDateTime.parse("2026-12-05T15:00:00+01:00[Europe/Berlin]").toInstant().toEpochMilli()
    private val yesterday = now - 24 * 3_600_000L
    private val f = Formatters(FakeClock(now), zone)
    private val model = LibraryModel(f, StatusCopy(f))
    private val settings = Settings()

    private fun item(
        id: Long, name: String, size: Long = 100, state: ItemState = ItemState.QUEUED, project: String = "ep3",
        added: Long = now - 1000 * id, mime: String = "video/mp4", duration: Long? = null, uploaded: Long = 0,
    ) = TaggedItem(
        id = id, mediaStoreId = id, contentUri = "content://media/$id", displayName = name, sizeBytes = size,
        dateAddedMillis = added, mimeType = mime, durationMs = duration, project = project, sessionId = null,
        state = state, bytesUploaded = uploaded, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
    )

    private fun view(project: String? = "ep3", upload: CurrentUpload? = null, progress: Progress? = null) = StatusView(
        StatusSnapshot(
            false, BlockedReason.NONE, 0, 0, 0, upload, project, null, ConnectionResult.NotYet, SyncRunState.NONE, false,
        ),
        progress,
    )

    private fun ok(vararg files: RemoteFile) = RemoteResult.Ok(files.toList(), "Primary")

    private fun build(
        items: List<TaggedItem> = emptyList(),
        listing: RemoteResult<List<RemoteFile>>? = null,
        last: Long? = null,
        view: StatusView = view(),
        settings: Settings = this.settings,
    ) = model.build(items, listing, last, view, settings)

    private fun Library.rows() = groups.flatMap { it.items }

    @Test fun mergesMatchingNameAndSize() {
        val rows = build(listOf(item(1, "a.mp4", 100, ItemState.DONE)), ok(RemoteFile("a.mp4", 100, now))).rows()
        assertEquals(1, rows.size)
        assertEquals(1L, rows[0].itemId)
        assertTrue(rows[0].hasRemoteFile)
        assertFalse(rows[0].remoteOnly)
        assertEquals(StatusText("On editing machine", ColorToken.SUCCESS), rows[0].label)
    }

    @Test fun sizeMismatchStaysSeparate() {
        val rows = build(listOf(item(1, "a.mp4", 100)), ok(RemoteFile("a.mp4", 99, now - 5000))).rows()
        assertEquals(2, rows.size)
        val local = rows.single { it.itemId == 1L }
        val remote = rows.single { it.itemId == null }
        assertFalse(local.hasRemoteFile)
        assertTrue(remote.remoteOnly)
        assertEquals(StatusText("Only on editing machine", ColorToken.MUTED), remote.label)
    }

    @Test fun staleSizeMergesOnUploadedBytes() {
        val lib = build(listOf(item(1, "a.mp4", 0, ItemState.DONE, uploaded = 500)), ok(RemoteFile("a.mp4", 500, now)))
        assertEquals(1, lib.rows().size)
        assertEquals("~/Videos/YouTube/ep3 · 1 file · ${f.size(500)} (${f.size(500)} on phone)", lib.header?.text)
    }

    @Test fun partFilesAreIgnored() {
        val lib = build(emptyList(), ok(RemoteFile("b.mp4.part", 50, now)))
        assertEquals(0, lib.rows().size)
        assertEquals(0, lib.header?.fileCount)
    }

    @Test fun groupsNewestFirstWithRemoteOnlyByMtime() {
        val lib = build(
            listOf(item(1, "a.mp4", added = now - 2000), item(2, "b.mp4", added = now - 1000)),
            ok(RemoteFile("old.mp4", 10, yesterday)),
        )
        assertEquals(listOf("Today", f.dayLabel(yesterday)), lib.groups.map { it.label })
        assertEquals(listOf("b.mp4", "a.mp4"), lib.groups[0].items.map { it.name })
        assertEquals(listOf("old.mp4"), lib.groups[1].items.map { it.name })
    }

    @Test fun headerCountsMergedList() {
        val lib = build(
            listOf(item(1, "a.mp4", 100), item(2, "b.mp4", 200)),
            ok(RemoteFile("c.mp4", 300, now - 9000)),
        )
        assertEquals("~/Videos/YouTube/ep3 · 3 files · ${f.size(600)} (${f.size(300)} on phone)", lib.header?.text)
        assertEquals(3, lib.header?.fileCount)
        assertEquals(600L, lib.header?.totalBytes)
    }

    @Test fun headerCountsOnlyClipsStillOnThePhone() {
        val lib = build(
            listOf(item(1, "a.mp4", 100, ItemState.DONE), item(2, "b.mp4", 200, ItemState.DONE).copy(phoneDeleted = true)),
            ok(RemoteFile("a.mp4", 100, now), RemoteFile("b.mp4", 200, now)),
        )
        assertEquals("~/Videos/YouTube/ep3 · 2 files · ${f.size(300)} (${f.size(100)} on phone)", lib.header?.text)
        assertEquals(100L, lib.header?.phoneBytes)
    }

    @Test fun headerSaysNoneOnPhoneWhenEverythingIsDeleted() {
        val gone = item(1, "a.mp4", 100, ItemState.DONE).copy(phoneDeleted = true)
        val lib = build(listOf(gone), ok(RemoteFile("a.mp4", 100, now)))
        assertEquals("~/Videos/YouTube/ep3 · 1 file · ${f.size(100)} (none on phone)", lib.header?.text)
    }

    @Test fun headerSingularFile() {
        assertEquals("~/Videos/YouTube/ep3 · 1 file · ${f.size(100)} (${f.size(100)} on phone)", build(listOf(item(1, "a.mp4"))).header?.text)
    }

    @Test fun headerUsesProjectsFolder() {
        val lib = build(listOf(item(1, "a.mp4")), settings = Settings(projectsFolder = "/srv/proj"))
        assertEquals("/srv/proj/ep3 · 1 file · ${f.size(100)} (${f.size(100)} on phone)", lib.header?.text)
    }

    @Test fun noProjectGivesEmptyLibrary() {
        val lib = build(listOf(item(1, "a.mp4")), view = view(project = null))
        assertNull(lib.header)
        assertEquals(0, lib.groups.size)
        assertNull(lib.note)
    }

    @Test fun otherProjectItemsHidden() {
        val rows = build(listOf(item(1, "a.mp4"), item(2, "z.mp4", project = "other"))).rows()
        assertEquals(listOf("a.mp4"), rows.map { it.name })
    }

    @Test fun queuedLabel() {
        assertEquals(StatusText("Queued", ColorToken.MUTED), build(listOf(item(1, "a.mp4"))).rows()[0].label)
    }

    @Test fun uploadingCurrentRow() {
        val v = view(upload = CurrentUpload(1, "a.mp4", "Primary"), progress = Progress(42, 100))
        val row = build(listOf(item(1, "a.mp4", state = ItemState.UPLOADING)), view = v).rows()[0]
        assertEquals(StatusText("Uploading 42% · Primary", ColorToken.ACCENT), row.label)
        assertTrue(row.highlighted)
        assertEquals(42, row.progressPercent)
    }

    @Test fun uploadingNonCurrentRow() {
        val row = build(listOf(item(1, "a.mp4", state = ItemState.UPLOADING))).rows()[0]
        assertEquals("Uploading 0%", row.label.text)
        assertEquals(0, row.progressPercent)
        assertTrue(row.highlighted)
    }

    @Test fun failedRowIsTappable() {
        val row = build(listOf(item(1, "a.mp4", state = ItemState.FAILED))).rows()[0]
        assertEquals(StatusText("Failed · tap to retry", ColorToken.DANGER), row.label)
        assertTrue(row.tapRetries)
    }

    @Test fun localMeta() {
        val row = build(listOf(item(1, "a.mp4", 100, added = now - 1000))).rows()[0]
        assertEquals("${f.size(100)} · ${f.time(now - 1000)}", row.meta)
    }

    @Test fun remoteOnlyMetaIsSizeOnly() {
        val row = build(emptyList(), ok(RemoteFile("c.mp4", 300, now))).rows()[0]
        assertEquals(f.size(300), row.meta)
        assertNull(row.contentUri)
    }

    @Test fun videoDuration() {
        assertEquals("1:18", build(listOf(item(1, "a.mp4", duration = 78_000))).rows()[0].duration)
    }

    @Test fun photoHasNoDuration() {
        assertNull(build(listOf(item(1, "a.jpg", mime = "image/jpeg", duration = 78_000))).rows()[0].duration)
    }

    @Test fun actionsQueued() = assertEquals(listOf(RowAction.UNTAG), build(listOf(item(1, "a.mp4"))).rows()[0].actions)

    @Test fun actionsFailed() = assertEquals(
        listOf(RowAction.UNTAG, RowAction.RETRY),
        build(listOf(item(1, "a.mp4", state = ItemState.FAILED))).rows()[0].actions,
    )

    @Test fun actionsMergedDone() = assertEquals(
        listOf(RowAction.UNTAG, RowAction.DELETE_PHONE, RowAction.DELETE_REMOTE),
        build(listOf(item(1, "a.mp4", 100, ItemState.DONE)), ok(RemoteFile("a.mp4", 100, now))).rows()[0].actions,
    )

    @Test fun actionsRemoteOnly() = assertEquals(
        listOf(RowAction.DELETE_REMOTE),
        build(emptyList(), ok(RemoteFile("c.mp4", 300, now))).rows()[0].actions,
    )

    private fun unreachable(listing: RemoteResult<List<RemoteFile>>) {
        val lib = build(listOf(item(1, "a.mp4")), listing, last = now - 5 * 60_000L)
        assertEquals(listOf("a.mp4"), lib.rows().map { it.name })
        assertEquals(StatusText("Editing machine not reachable · last listed 5 min ago", ColorToken.WARNING), lib.note)
        assertEquals(1, lib.header?.fileCount)
    }

    @Test fun noRouteNote() = unreachable(RemoteResult.NoRoute)
    @Test fun hostKeyChangedNote() = unreachable(RemoteResult.HostKeyChanged)
    @Test fun failedNote() = unreachable(RemoteResult.Failed("x"))

    @Test fun neverListedNote() {
        val lib = build(listOf(item(1, "a.mp4")), RemoteResult.NoRoute, last = null)
        assertEquals(StatusText("Editing machine not reachable", ColorToken.WARNING), lib.note)
    }

    @Test fun notListedYetHasNoNote() {
        val lib = build(listOf(item(1, "a.mp4")), null)
        assertNull(lib.note)
        assertEquals(1, lib.rows().size)
    }

    @Test fun queuedRowWithRefreshedSizeShowsSourceSize() {
        val lib = build(listOf(item(1, "a.mp4", size = 5_000_000, state = ItemState.QUEUED, uploaded = 1_000)))
        assertTrue(lib.rows()[0].meta.startsWith(f.size(5_000_000)))
        assertEquals(5_000_000L, lib.header!!.totalBytes)
        assertTrue(lib.header!!.text.endsWith("${f.size(5_000_000)} (${f.size(5_000_000)} on phone)"))
    }

    @Test fun deletePhoneOnlyWhenRemoteSizeMatchesExactly() {
        val done = item(1, "a.mp4", 100, ItemState.DONE)
        assertFalse(RowAction.DELETE_PHONE in build(listOf(done), ok(RemoteFile("a.mp4", 99, now))).rows().single { it.itemId == 1L }.actions)
        assertFalse(RowAction.DELETE_PHONE in build(listOf(done), null).rows()[0].actions)
        assertFalse(RowAction.DELETE_PHONE in build(listOf(item(2, "b.mp4", 100, ItemState.QUEUED)), ok(RemoteFile("b.mp4", 100, now))).rows()[0].actions)
    }

    @Test fun headerCountsFreeableClips() {
        val lib = build(
            listOf(item(1, "a.mp4", 100, ItemState.DONE), item(2, "b.mp4", 50, ItemState.DONE), item(3, "c.mp4", 70, ItemState.QUEUED)),
            ok(RemoteFile("a.mp4", 100, now), RemoteFile("b.mp4", 50, now), RemoteFile("c.mp4", 70, now)),
        )
        assertEquals(2, lib.header!!.freeableCount)
        assertEquals(150L, lib.header!!.freeableBytes)
    }

    @Test fun phoneDeletedRowShowsAsOnlyOnEditingMachine() {
        val gone = item(1, "a.mp4", 100, ItemState.DONE).copy(phoneDeleted = true)
        val rows = build(listOf(gone), ok(RemoteFile("a.mp4", 100, now))).rows()
        val row = rows.single()
        assertEquals(1L, row.itemId)
        assertTrue(row.phoneDeleted)
        assertTrue(row.remoteOnly)
        assertNull(row.contentUri)
        assertEquals(StatusText("Only on editing machine", ColorToken.MUTED), row.label)
        assertEquals(listOf(RowAction.DELETE_REMOTE), row.actions)
    }

    @Test fun phoneDeletedRowStaysWhenOffline() {
        val gone = item(1, "a.mp4", 100, ItemState.DONE).copy(phoneDeleted = true)
        val lib = build(listOf(gone), RemoteResult.NoRoute)
        assertEquals(1, lib.rows().size)
        assertEquals(0, lib.header!!.freeableCount)
    }

}
