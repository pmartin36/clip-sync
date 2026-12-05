package dev.clipsync.ui.format

import java.time.LocalDate

data class DayGroup<T>(val day: LocalDate, val label: String, val items: List<T>)

class DayGrouping(private val formatters: Formatters) {
    /** Groups by local day, newest day first and newest item first within a day. */
    fun <T> group(items: List<T>, millisOf: (T) -> Long): List<DayGroup<T>> =
        items.sortedByDescending(millisOf)
            .groupBy { formatters.localDate(millisOf(it)) }
            .map { (day, dayItems) -> DayGroup(day, formatters.dayLabel(millisOf(dayItems.first())), dayItems) }
}
