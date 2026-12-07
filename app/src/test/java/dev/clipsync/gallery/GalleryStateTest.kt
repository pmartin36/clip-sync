package dev.clipsync.gallery

import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.queuedItem
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GalleryStateTest {
    @get:Rule val stores = TestStores()

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val formatters = Formatters(FakeClock(now), ZoneOffset.UTC)
    private fun name(s: String) = ProjectName.parse(s)!!
    private fun video(id: Long, at: Long, duration: Long? = 65_000) =
        MediaItem(id, "content://v/$id", "v$id.mp4", 10, at, "video/mp4", duration, false)
    private fun photo(id: Long, at: Long) = MediaItem(id, "content://i/$id", "i$id.jpg", 10, at, "image/jpeg", null, false)
    private fun ids(items: List<MediaItem>) = items.map { it.mediaStoreId }

    private val today1 = video(1, now - 1000)
    private val today2 = video(2, now - 2000)
    private val yest1 = video(3, now - day)
    private val yest2 = video(4, now - day - 1000)
    private val pic = photo(5, now - 3000)

    private fun loaded(target: String? = "ep2", tags: Map<Long, String> = emptyMap()) =
        GalleryState.initial(target?.let(::name)).withMedia(listOf(today1, today2, yest1, yest2, pic)).withTags(tags)

    @Test fun defaults() {
        val s = GalleryState.initial(name("ep1"))
        assertTrue(s.filters.videos)
        assertFalse(s.filters.photos)
        assertFalse(s.filters.hideSynced)
        assertEquals(name("ep1"), s.target)
        assertTrue(s.selected.isEmpty())
        assertNull(s.buttonText)
    }

    @Test fun targetDefaultsToCurrentProjectAndChangeLeavesSettings() = runTest {
        val settings = stores.settingsRepository
        settings.setCurrentProject(name("ep1"))
        val s = GalleryState.initial(settings.current().currentProject)
        assertEquals(name("ep1"), s.target)
        assertEquals(name("ep2"), s.withTarget(name("ep2")).target)
        assertEquals(name("ep1"), settings.current().currentProject)
    }

    @Test fun defaultVisibleIsVideosOnly() = assertEquals(listOf(1L, 2L, 3L, 4L), ids(loaded().visible))

    @Test fun photosFilterIncludesImages() =
        assertTrue(5L in ids(loaded().withFilters(GalleryFilters(photos = true)).visible))

    @Test fun videosOffHidesVideos() =
        assertEquals(listOf(5L), ids(loaded().withFilters(GalleryFilters(videos = false, photos = true)).visible))

    @Test fun hideSyncedDropsItemsTaggedToAnyProject() {
        val s = loaded(tags = mapOf(1L to "ep1", 2L to "ep2")).withFilters(GalleryFilters(hideSynced = true))
        assertEquals(listOf(3L, 4L), ids(s.visible))
    }

    @Test fun turningPhotosOffPrunesSelectedImage() {
        val s = loaded().withFilters(GalleryFilters(photos = true)).toggle(5).withFilters(GalleryFilters(photos = false))
        assertTrue(s.selected.isEmpty())
        assertNull(s.buttonText)
    }

    @Test fun hideSyncedPrunesSelectedItemThatBecameTagged() {
        val selected = loaded().toggle(1)
        assertEquals(setOf(1L), selected.selected)
        val s = selected.withTags(mapOf(1L to "ep1")).withFilters(GalleryFilters(hideSynced = true))
        assertTrue(s.selected.isEmpty())
        assertNull(s.buttonText)
    }

    @Test fun selectableFalseForTaggedToTargetAndOtherTrueForUntagged() {
        val s = loaded(tags = mapOf(1L to "ep2", 2L to "ep1"))
        assertFalse(s.selectable(1))
        assertFalse(s.selectable(2))
        assertTrue(s.selectable(3))
    }

    @Test fun toggleOfItemTaggedToOtherProjectIsNoOp() {
        val s = loaded(tags = mapOf(1L to "ep1")).toggle(1)
        assertTrue(s.selected.isEmpty())
        assertNull(s.buttonText)
    }

    @Test fun toggleOfItemTaggedToTargetIsNoOp() {
        val s = loaded(tags = mapOf(1L to "ep2")).toggle(1)
        assertTrue(s.selected.isEmpty())
        assertNull(s.buttonText)
    }

    @Test fun mixedToggleSelectsOnlyUntaggedAndCountsThem() {
        val s = loaded(tags = mapOf(1L to "ep1")).toggle(1).toggle(2).toggle(3)
        assertEquals(listOf(2L, 3L), ids(s.selection))
        assertEquals("Add 2 to ep2", s.buttonText)
    }

    @Test fun toggleDaySkipsTaggedItemsAndFlipsToClear() {
        val d1 = formatters.localDate(now - 1000)
        val s = loaded(tags = mapOf(1L to "ep1")).toggleDay(d1, formatters)
        assertEquals(setOf(2L), s.selected)
        assertEquals(DayAction.CLEAR, s.days(formatters).first { it.day == d1 }.action)
        assertEquals("Clear", s.days(formatters).first { it.day == d1 }.actionLabel)
        assertTrue(s.toggleDay(d1, formatters).selected.isEmpty())
    }

    @Test fun toggleDayOfFullyTaggedDayChangesNothingAndReadsSelectAll() {
        val d1 = formatters.localDate(now - 1000)
        val s = loaded(tags = mapOf(1L to "ep1", 2L to "ep2")).toggleDay(d1, formatters)
        assertTrue(s.selected.isEmpty())
        assertEquals(DayAction.SELECT_ALL, s.days(formatters).first { it.day == d1 }.action)
    }

    @Test fun selectionDefensivelyDropsTaggedIdsSetByCopy() {
        val s = loaded(tags = mapOf(1L to "ep1")).copy(selected = setOf(1L, 2L))
        assertEquals(listOf(2L), ids(s.selection))
        assertEquals("Add 1 to ep2", s.buttonText)
    }

    @Test fun tileSelectableFlagFollowsTags() {
        val tiles = loaded(tags = mapOf(1L to "ep1")).days(formatters).flatMap { it.tiles }
        assertFalse(tiles.first { it.item.mediaStoreId == 1L }.selectable)
        assertTrue(tiles.first { it.item.mediaStoreId == 2L }.selectable)
    }

    @Test fun toggleSelectsThenDeselects() {
        assertEquals(listOf(1L), ids(loaded().toggle(1).selection))
        assertTrue(loaded().toggle(1).toggle(1).selection.isEmpty())
    }

    @Test fun toggleOfInvisibleIdIsNoOp() = assertTrue(loaded().toggle(5).selected.isEmpty())

    @Test fun toggleDaySelectsExactlyThatDaysItemsAndFlipsAction() {
        val d1 = formatters.localDate(now - 1000)
        val d2 = formatters.localDate(now - day)
        val s = loaded().toggleDay(d1, formatters)
        assertEquals(setOf(1L, 2L), s.selected)
        val days = s.days(formatters)
        assertEquals(DayAction.CLEAR, days.first { it.day == d1 }.action)
        assertEquals("Clear", days.first { it.day == d1 }.actionLabel)
        assertEquals(DayAction.SELECT_ALL, days.first { it.day == d2 }.action)
        assertEquals("Select all", days.first { it.day == d2 }.actionLabel)
    }

    @Test fun toggleDayAgainDeselects() {
        val d1 = formatters.localDate(now - 1000)
        assertTrue(loaded().toggleDay(d1, formatters).toggleDay(d1, formatters).selected.isEmpty())
    }

    @Test fun partiallySelectedDayShowsSelectAllAndToggleCompletesIt() {
        val d1 = formatters.localDate(now - 1000)
        val s = loaded().toggle(1)
        assertEquals(DayAction.SELECT_ALL, s.days(formatters).first { it.day == d1 }.action)
        assertEquals(setOf(1L, 2L), s.toggleDay(d1, formatters).selected)
    }

    @Test fun buttonTextWithSelection() = assertEquals("Add 2 to ep2", loaded().toggle(1).toggle(2).buttonText)
    @Test fun buttonTextNullWithNoSelection() = assertNull(loaded().buttonText)
    @Test fun buttonTextNullWithoutTarget() = assertNull(loaded(target = null).toggle(1).buttonText)

    @Test fun badgeTaggedToTarget() =
        assertEquals(GalleryBadge("in this project", true), loaded(tags = mapOf(1L to "ep2")).badge(1))

    @Test fun badgeTaggedToOtherProject() =
        assertEquals(GalleryBadge("in ep1", false), loaded(tags = mapOf(1L to "ep1")).badge(1))

    @Test fun badgeFollowsTargetChange() =
        assertEquals(GalleryBadge("in this project", true), loaded(tags = mapOf(1L to "ep1")).withTarget(name("ep1")).badge(1))

    @Test fun badgeNullWhenUntagged() = assertNull(loaded().badge(1))

    @Test fun tileCarriesSameBadge() {
        val s = loaded(tags = mapOf(1L to "ep1"))
        val tile = s.days(formatters).flatMap { it.tiles }.first { it.item.mediaStoreId == 1L }
        assertEquals(s.badge(1), tile.badge)
    }

    @Test fun daysNewestFirstWithTodayLabel() {
        val days = loaded().days(formatters)
        assertEquals(2, days.size)
        assertEquals("Today", days[0].label)
        assertEquals(listOf(1L, 2L), ids(days[0].tiles.map { it.item }))
        assertEquals(listOf(3L, 4L), ids(days[1].tiles.map { it.item }))
    }

    @Test fun tileDurationForVideoAndNullForImage() {
        val tiles = loaded().withFilters(GalleryFilters(photos = true)).days(formatters).flatMap { it.tiles }
        assertEquals("1:05", tiles.first { it.item.mediaStoreId == 1L }.duration)
        assertNull(tiles.first { it.item.mediaStoreId == 5L }.duration)
    }

    @Test fun tagsLookupReturnsProjectsAndOmitsUntagged() = runTest {
        stores.taggedItemDao.insertIgnore(queuedItem(video(1, 1000), "ep1", null))
        val got = GalleryTags.lookup(stores.taggedItemDao, listOf(1L, 2L))
        assertEquals(mapOf(1L to "ep1"), got)
    }

    @Test fun tagsLookupHandlesMoreThanTwoChunks() = runTest {
        stores.taggedItemDao.insertIgnore(queuedItem(video(7, 1000), "ep1", null))
        stores.taggedItemDao.insertIgnore(queuedItem(video(1150, 1000), "ep2", null))
        val got = GalleryTags.lookup(stores.taggedItemDao, (1L..1200L).toList())
        assertEquals(mapOf(7L to "ep1", 1150L to "ep2"), got)
    }
}
