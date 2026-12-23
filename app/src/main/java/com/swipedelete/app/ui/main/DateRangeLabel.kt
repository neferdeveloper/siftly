package com.swipedelete.app.ui.main

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Calendar dates are local. Print the shared month and year only once. */
object DateRangeLabel {
    private val locale = Locale.forLanguageTag("tr-TR")
    private val full = DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
    private val short = DateTimeFormatter.ofPattern("d MMMM", locale)

    fun format(from: Long, to: Long): String {
        val zone = ZoneId.systemDefault()
        fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return format(local(from), local(to))
    }

    fun format(start: LocalDate, end: LocalDate): String = when {
        start == end -> full.format(start)
        start.year != end.year -> "${full.format(start)} – ${full.format(end)}"
        start.month != end.month -> "${short.format(start)} – ${full.format(end)}"
        else -> "${start.dayOfMonth}–${full.format(end)}"
    }
}
