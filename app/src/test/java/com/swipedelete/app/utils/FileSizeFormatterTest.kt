package com.swipedelete.app.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class FileSizeFormatterTest {

    @Test
    fun bytesStayBytes() {
        assertEquals("0 B", FileSizeFormatter.format(0))
        assertEquals("512 B", FileSizeFormatter.format(512))
        assertEquals("1023 B", FileSizeFormatter.format(1023))
    }

    @Test
    fun kilobytesUseWholeNumber() {
        assertEquals("1 KB", FileSizeFormatter.format(1024))
        assertEquals("10 KB", FileSizeFormatter.format(10 * 1024))
    }

    @Test
    fun megabytesUseOneDecimal() {
        assertEquals("1.0 MB", FileSizeFormatter.format(1024L * 1024L))
        assertEquals("2.5 MB", FileSizeFormatter.format((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun gigabytesUseTwoDecimals() {
        assertEquals("1.00 GB", FileSizeFormatter.format(1024L * 1024L * 1024L))
    }
}
