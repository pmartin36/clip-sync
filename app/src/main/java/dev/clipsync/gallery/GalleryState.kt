package dev.clipsync.gallery

import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.TagRule
import dev.clipsync.ui.format.DayGrouping
import dev.clipsync.ui.format.Formatters
import java.time.LocalDate

data class GalleryFilters(val videos: Boolean = true, val photos: Boolean = false, val hideSynced: Boolean = false)
data class GalleryBadge(val text: String, val showCheck: Boolean)
data class GalleryTile(val item: MediaItem, val selected: Boolean, val selectable: Boolean, val badge: GalleryBadge?, val duration: String?)
enum class DayAction { SELECT_ALL, CLEAR }
data class GalleryDay(val day: LocalDate, val label: String, val action: DayAction, val actionLabel: String, val tiles: List<GalleryTile>)

data class GalleryState(
    val target: ProjectName?,
    val filters: GalleryFilters = GalleryFilters(),
    val media: List<MediaItem> = emptyList(),
    val tags: Map<Long, String> = emptyMap(),
    val selected: Set<Long> = emptySet(),
) {
    val visible: List<MediaItem> get() = media.filter {
        (if (TagRule.isVideo(it.mimeType)) filters.videos else TagRule.isPhoto(it.mimeType) && filters.photos) &&
            !(filters.hideSynced && it.mediaStoreId in tags)
    }
    val selection: List<MediaItem> get() = visible.filter { it.mediaStoreId in selected && selectable(it.mediaStoreId) }
    val buttonText: String? get() {
        val t = target ?: return null
        return if (selection.isEmpty()) null else GalleryCopy.add(selection.size, t.value)
    }

    fun selectable(mediaStoreId: Long): Boolean = mediaStoreId !in tags

    fun badge(mediaStoreId: Long): GalleryBadge? {
        val tag = tags[mediaStoreId] ?: return null
        return if (tag == target?.value) GalleryBadge(GalleryCopy.IN_THIS_PROJECT, true) else GalleryBadge(GalleryCopy.inProject(tag), false)
    }

    fun days(formatters: Formatters): List<GalleryDay> =
        DayGrouping(formatters).group(visible) { it.dateAddedMillis }.map { group ->
            val tiles = group.items.map { item ->
                GalleryTile(
                    item = item,
                    selected = item.mediaStoreId in selected,
                    selectable = selectable(item.mediaStoreId),
                    badge = badge(item.mediaStoreId),
                    duration = item.durationMs?.takeIf { TagRule.isVideo(item.mimeType) }?.let(formatters::duration),
                )
            }
            val pickable = tiles.filter { it.selectable }
            val action = if (pickable.isNotEmpty() && pickable.all { it.selected }) DayAction.CLEAR else DayAction.SELECT_ALL
            GalleryDay(group.day, group.label, action, GalleryCopy.dayAction(action), tiles)
        }

    fun withFilters(f: GalleryFilters): GalleryState = copy(filters = f).pruned()
    fun withMedia(items: List<MediaItem>): GalleryState = copy(media = items).pruned()
    fun withTags(tags: Map<Long, String>): GalleryState = copy(tags = tags).pruned()
    fun withTarget(project: ProjectName): GalleryState = copy(target = project)

    fun toggle(mediaStoreId: Long): GalleryState = when {
        visible.none { it.mediaStoreId == mediaStoreId } -> this
        mediaStoreId in selected -> copy(selected = selected - mediaStoreId)
        !selectable(mediaStoreId) -> this
        else -> copy(selected = selected + mediaStoreId)
    }

    fun toggleDay(day: LocalDate, formatters: Formatters): GalleryState {
        val dayIds = visible
            .filter { formatters.localDate(it.dateAddedMillis) == day && selectable(it.mediaStoreId) }
            .map { it.mediaStoreId }
            .toSet()
        if (dayIds.isEmpty()) return this
        return copy(selected = if (selected.containsAll(dayIds)) selected - dayIds else selected + dayIds)
    }

    private fun pruned(): GalleryState {
        val ids = visible.filter { selectable(it.mediaStoreId) }.mapTo(HashSet()) { it.mediaStoreId }
        return if (ids.containsAll(selected)) this else copy(selected = selected.filterTo(HashSet()) { it in ids })
    }

    companion object {
        fun initial(currentProject: ProjectName?): GalleryState = GalleryState(target = currentProject)
    }
}

object GalleryTags {
    const val CHUNK = 500
    suspend fun lookup(dao: TaggedItemDao, ids: List<Long>): Map<Long, String> {
        val out = HashMap<Long, String>()
        ids.chunked(CHUNK).forEach { chunk -> dao.byMediaStoreIds(chunk).forEach { out[it.mediaStoreId] = it.project } }
        return out
    }
}
