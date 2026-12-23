package com.swipedelete.app.ui.main

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DateRangeLabelTest {
    private val day = LocalDate.of(2026, 12, 10)

    @Test fun singleDay() = assertEquals("10 Aralık 2026", DateRangeLabel.format(day, day))
    @Test fun sameMonth() = assertEquals("10–31 Aralık 2026", DateRangeLabel.format(day, day.withDayOfMonth(31)))
    @Test fun differentMonths() = assertEquals("30 Kasım – 10 Aralık 2026", DateRangeLabel.format(day.minusDays(10), day))
    @Test fun differentYears() = assertEquals("10 Aralık 2026 – 1 Ocak 2027", DateRangeLabel.format(day, day.plusDays(22)))
}
