package dev.clipsync.ui.format

import dev.clipsync.core.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class FormattersTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(s: String) = ZonedDateTime.parse("$s[Europe/Berlin]").toInstant().toEpochMilli()
    private val clock = FakeClock(ms("2026-12-04T15:00:00+01:00"))
    private val f = Formatters(clock, berlin)
    private val kb = 1024.0
    private val mb = kb * 1024
    private val gb = mb * 1024

    @Test fun size48Kb() = assertEquals("48 KB", f.size(49152))
    @Test fun sizeMbOneDecimal() = assertEquals("8.2 MB", f.size((8.2 * mb).toLong()))
    @Test fun sizeMbNoDecimal() = assertEquals("640 MB", f.size((640 * mb).toLong()))
    @Test fun sizeGbOneDecimal() = assertEquals("1.1 GB", f.size((1.1 * gb).toLong()))
    @Test fun sizeGb96() = assertEquals("9.6 GB", f.size((9.6 * gb).toLong()))
    @Test fun sizeKeepsPointZero() = assertEquals("2.0 GB", f.size((2 * gb).toLong()))
    @Test fun sizeRoundingCarry() = assertEquals("10 MB", f.size((9.96 * mb).toLong()))
    @Test fun sizeUnitPromotion() = assertEquals("1.0 MB", f.size((1023.7 * kb).toLong()))
    @Test fun sizeBelowOneKb() = assertEquals("0.5 KB", f.size(512))
    @Test fun sizeZero() = assertEquals("0.0 KB", f.size(0))
    @Test fun sizeLocaleIndependent() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("8.2 MB", f.size((8.2 * mb).toLong()))
        } finally { Locale.setDefault(old) }
    }

    @Test fun time1441() = assertEquals("14:41", f.time(ms("2026-12-04T14:41:00+01:00")))
    @Test fun timePadsHour() = assertEquals("09:05", f.time(ms("2026-12-04T09:05:00+01:00")))
    @Test fun timeHonorsZone() =
        assertEquals("13:41", Formatters(clock, ZoneId.of("UTC")).time(ms("2026-12-04T14:41:00+01:00")))

    @Test fun duration118() = assertEquals("1:18", f.duration(78000))
    @Test fun duration402() = assertEquals("4:02", f.duration(242000))
    @Test fun durationOverHour() = assertEquals("1:02:03", f.duration(3723000))
    @Test fun durationExactHour() = assertEquals("1:00:00", f.duration(3600000))
    @Test fun durationFloorsSeconds() = assertEquals("0:59", f.duration(59999))
    @Test fun durationZero() = assertEquals("0:00", f.duration(0))

    private val midnight = Formatters(FakeClock(ms("2026-12-04T00:00:30+01:00")), berlin)
    @Test fun dayLabelTodayJustAfterMidnight() = assertEquals("Today", midnight.dayLabel(ms("2026-12-04T00:00:10+01:00")))
    @Test fun dayLabelYesterdayJustBeforeMidnight() = assertEquals("Dec 3", midnight.dayLabel(ms("2026-12-03T23:59:30+01:00")))
    @Test fun dayLabelSeptember() = assertEquals("Sep 5", f.dayLabel(ms("2026-09-05T12:00:00+02:00")))

    @Test fun pickerDateToday() = assertEquals("today", f.pickerDate(ms("2026-12-04T01:00:00+01:00")))
    @Test fun pickerDateOtherDay() = assertEquals("Dec 3", f.pickerDate(ms("2026-12-03T10:00:00+01:00")))

    @Test fun clipCountOne() = assertEquals("1 clip", f.clipCount(1))
    @Test fun clipCountMany() = assertEquals("12 clips", f.clipCount(12))
    @Test fun clipCountZero() = assertEquals("0 clips", f.clipCount(0))

    @Test fun projectCountOne() = assertEquals("1 project", f.projectCount(1))
    @Test fun projectCountMany() = assertEquals("7 projects", f.projectCount(7))
    @Test fun fileCountOne() = assertEquals("1 file", f.fileCount(1))
    @Test fun fileCountMany() = assertEquals("3 files", f.fileCount(3))
    @Test fun fileCountZero() = assertEquals("0 files", f.fileCount(0))
    @Test fun projectCountZero() = assertEquals("0 projects", f.projectCount(0))
    @Test fun latency14() = assertEquals("14 ms", f.latency(14))

    private fun ago(delta: Long) = clock.now() - delta
    @Test fun relativeJustNow() = assertEquals("just now", f.relative(ago(10_000)))
    @Test fun relativeFuture() = assertEquals("just now", f.relative(ago(-5_000)))
    @Test fun relativeMinutes() = assertEquals("5 min ago", f.relative(ago(5 * 60_000)))
    @Test fun relativeLastMinute() = assertEquals("59 min ago", f.relative(ago(59 * 60_000 + 59_000)))
    @Test fun relativeSameDay() = assertEquals("13:00", f.relative(ago(2 * 3_600_000)))
    @Test fun relativePreviousDay() = assertEquals("Dec 3 14:41", f.relative(ms("2026-12-03T14:41:00+01:00")))
}
