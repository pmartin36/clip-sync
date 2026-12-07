package dev.clipsync.ui.format

import dev.clipsync.core.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val SIZE_UNITS = arrayOf("KB", "MB", "GB")

/** The single owner of user-visible size, time, duration, date and count text. */
class Formatters(private val clock: Clock, val zone: ZoneId) {
    fun size(bytes: Long): String {
        val total = maxOf(bytes, 0L).toDouble()
        var unit = when {
            total >= 1024.0 * 1024 * 1024 -> 2
            total >= 1024.0 * 1024 -> 1
            else -> 0
        }
        while (true) {
            val v = total / Math.pow(1024.0, (unit + 1).toDouble())
            val oneDecimal = Math.round(v * 10) / 10.0
            if (oneDecimal < 10) return String.format(Locale.US, "%.1f %s", oneDecimal, SIZE_UNITS[unit])
            val whole = Math.round(v)
            if (whole >= 1024 && unit < SIZE_UNITS.lastIndex) {
                unit++
                continue
            }
            return "$whole ${SIZE_UNITS[unit]}"
        }
    }

    fun time(millis: Long): String {
        val t = Instant.ofEpochMilli(millis).atZone(zone)
        return String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
    }

    fun duration(ms: Long): String {
        val s = maxOf(ms, 0L) / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
    }

    fun dayLabel(millis: Long): String = if (isToday(millis)) "Today" else monthDay(millis)

    fun pickerDate(millis: Long): String = if (isToday(millis)) "today" else monthDay(millis)

    fun clipCount(n: Int): String = if (n == 1) "1 clip" else "$n clips"

    fun projectCount(n: Int): String = if (n == 1) "1 project" else "$n projects"

    fun fileCount(n: Int): String = if (n == 1) "1 file" else "$n files"

    fun latency(ms: Long): String = "$ms ms"

    fun relative(millis: Long): String {
        val d = clock.now() - millis
        return when {
            d < 60_000 -> "just now"
            d < 3_600_000 -> "${d / 60_000} min ago"
            isToday(millis) -> time(millis)
            else -> monthDay(millis) + " " + time(millis)
        }
    }

    fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun isToday(millis: Long) = localDate(millis) == localDate(clock.now())

    private fun monthDay(millis: Long): String {
        val date = localDate(millis)
        return "${MONTHS[date.monthValue - 1]} ${date.dayOfMonth}"
    }
}
