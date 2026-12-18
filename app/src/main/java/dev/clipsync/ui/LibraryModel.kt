package dev.clipsync.ui

import dev.clipsync.data.Settings
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.sftp.RemoteFile
import dev.clipsync.sftp.RemoteResult
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusText
import dev.clipsync.status.StatusView
import dev.clipsync.sftp.RemotePaths
import dev.clipsync.tagging.TagRule
import dev.clipsync.ui.format.DayGroup
import dev.clipsync.ui.format.DayGrouping
import dev.clipsync.ui.format.Formatters

enum class RowAction { UNTAG, RETRY, DELETE_PHONE, DELETE_REMOTE }

data class LibraryRow(
    val itemId: Long?,
    val name: String,
    val meta: String,
    val contentUri: String?,
    val duration: String?,
    val label: StatusText,
    val progressPercent: Int?,
    val highlighted: Boolean,
    val hasRemoteFile: Boolean,
    val remoteOnly: Boolean,
    val phoneDeleted: Boolean,
    val tapRetries: Boolean,
    val actions: List<RowAction>,
    val millis: Long,
)

/** [freeableCount] clips ([freeableBytes]) can be deleted from the phone per the last listing; [phoneBytes] is what the project's clips still take up on the phone. */
data class LibraryHeader(
    val text: String,
    val fileCount: Int,
    val totalBytes: Long,
    val freeableCount: Int,
    val freeableBytes: Long,
    val phoneBytes: Long,
)

data class Library(val header: LibraryHeader?, val groups: List<DayGroup<LibraryRow>>, val note: StatusText?)

class LibraryModel(val formatters: Formatters, val statusCopy: StatusCopy) {
    private val grouping = DayGrouping(formatters)

    /** The only place local items and the remote listing are merged. */
    fun build(
        items: List<TaggedItem>,
        listing: RemoteResult<List<RemoteFile>>?,
        lastListedMillis: Long?,
        view: StatusView,
        settings: Settings,
    ): Library {
        val project = view.snapshot.project ?: return Library(null, emptyList(), null)
        val locals = items.filter { it.project == project }
        val remote = (listing as? RemoteResult.Ok)?.value?.filterNot { RemotePaths.isPart(it.name) }
        val note = when (listing) {
            RemoteResult.NoRoute, RemoteResult.HostKeyChanged, is RemoteResult.Failed -> statusCopy.notReachable(lastListedMillis)
            else -> null
        }
        val remoteByName = remote.orEmpty().associateBy { it.name }
        val freeable = remote?.let { PhoneDeletion.eligible(locals, it) }.orEmpty()
        val freeableIds = freeable.map { it.id }.toSet()
        val matched = mutableSetOf<String>()
        var total = 0L
        var onPhone = 0L

        val localRows = locals.map { item ->
            val current = view.snapshot.currentUpload?.takeIf { it.itemId == item.id }
            val progress = if (current != null) view.progress else null
            val localSize = maxOf(item.sizeBytes, item.bytesUploaded, progress?.totalBytes ?: 0L)
            val match = remoteByName[item.displayName]?.takeIf { it.size == item.sizeBytes || it.size == localSize }
            if (match != null) matched += match.name
            total += localSize
            if (!item.phoneDeleted) onPhone += localSize
            val uploading = item.state == ItemState.UPLOADING
            val failed = item.state == ItemState.FAILED
            val gone = item.phoneDeleted
            LibraryRow(
                itemId = item.id,
                name = item.displayName,
                meta = "${formatters.size(localSize)} · ${formatters.time(item.dateAddedMillis)}",
                contentUri = if (gone) null else item.contentUri,
                duration = if (TagRule.isVideo(item.mimeType) && item.durationMs != null) formatters.duration(item.durationMs) else null,
                label = statusCopy.rowLabel(item.state, progress, current?.route, remoteOnly = gone),
                progressPercent = if (uploading) (progress?.percent ?: 0) else null,
                highlighted = uploading,
                hasRemoteFile = match != null,
                remoteOnly = gone,
                phoneDeleted = gone,
                tapRetries = failed,
                actions = if (gone) listOf(RowAction.DELETE_REMOTE) else buildList {
                    add(RowAction.UNTAG)
                    if (failed) add(RowAction.RETRY)
                    if (item.id in freeableIds) add(RowAction.DELETE_PHONE)
                    if (match != null) add(RowAction.DELETE_REMOTE)
                },
                millis = item.dateAddedMillis,
            )
        }
        val remoteRows = remote.orEmpty().filter { it.name !in matched }.map { file ->
            total += file.size
            LibraryRow(
                itemId = null,
                name = file.name,
                meta = formatters.size(file.size),
                contentUri = null,
                duration = null,
                label = statusCopy.rowLabel(ItemState.DONE, null, null, remoteOnly = true),
                progressPercent = null,
                highlighted = false,
                hasRemoteFile = true,
                remoteOnly = true,
                phoneDeleted = false,
                tapRetries = false,
                actions = listOf(RowAction.DELETE_REMOTE),
                millis = file.mtime,
            )
        }
        val rows = localRows + remoteRows
        val path = RemotePaths.display(settings.projectsFolder, project)
        val header = LibraryHeader(
            "$path · ${formatters.fileCount(rows.size)} · ${formatters.size(total)} (${MainCopy.onPhone(onPhone, formatters)})",
            rows.size, total, freeable.size, freeable.sumOf { it.sizeBytes }, onPhone,
        )
        return Library(header, grouping.group(rows) { it.millis }, note)
    }
}
