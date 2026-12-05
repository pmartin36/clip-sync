package dev.clipsync.ui.format

import dev.clipsync.core.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DayGroupingTest {
    private fun ms(s: String) = ZonedDateTime.parse("$s[Europe/Berlin]").toInstant().toEpochMilli()
    private fun grouping(now: String) = DayGrouping(Formatters(FakeClock(ms(now)), ZoneId.of("Europe/Berlin")))

    @Test fun groupsNewestDayFirstAndItemsNewestFirst() {
        val a = ms("2026-12-04T10:00:00+01:00"); val b = ms("2026-12-04T12:00:00+01:00")
        val c = ms("2026-12-03T09:00:00+01:00"); val d = ms("2026-12-01T09:00:00+01:00")
        val e = ms("2026-12-03T18:00:00+01:00")
        val groups = grouping("2026-12-04T15:00:00+01:00").group(listOf(c, d, a, e, b)) { it }
        assertEquals(listOf("Today", "Dec 3", "Dec 1"), groups.map { it.label })
        assertEquals(listOf(listOf(b, a), listOf(e, c), listOf(d)), groups.map { it.items })
    }

    @Test fun splitsAtLocalMidnightNotUtc() {
        val before = ms("2026-12-03T23:59:30+01:00"); val after = ms("2026-12-04T00:00:10+01:00")
        val groups = grouping("2026-12-04T12:00:00+01:00").group(listOf(before, after)) { it }
        assertEquals(listOf("Today", "Dec 3"), groups.map { it.label })
    }

    @Test fun equalTimestampsKeepInputOrder() {
        val t = ms("2026-12-04T10:00:00+01:00")
        val groups = grouping("2026-12-04T15:00:00+01:00").group(listOf("x" to t, "y" to t, "z" to t)) { it.second }
        assertEquals(listOf("x", "y", "z"), groups.single().items.map { it.first })
    }

    @Test fun emptyInput() = assertEquals(0, grouping("2026-12-04T15:00:00+01:00").group(emptyList<Long>()) { it }.size)
}
