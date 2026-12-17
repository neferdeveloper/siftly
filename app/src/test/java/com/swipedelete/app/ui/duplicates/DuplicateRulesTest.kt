package com.swipedelete.app.ui.duplicates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateRulesTest {

    @Test
    fun savingsIsTotalMinusLargest() {
        assertEquals(0L, DuplicateRules.savingsBytes(emptyList()))
        assertEquals(0L, DuplicateRules.savingsBytes(listOf(100L)))
        assertEquals(100L, DuplicateRules.savingsBytes(listOf(100L, 100L)))
        assertEquals(90L, DuplicateRules.savingsBytes(listOf(100L, 50L, 40L)))
    }

    @Test
    fun similarPixelsShareAHash() {
        val pattern = IntArray(64) { index -> if (index % 3 == 0) 0xFFFFFFFF.toInt() else 0xFF101010.toInt() }
        val almost = pattern.copyOf()
        almost[1] = pattern[1] xor 0x00FFFFFF
        val inverted = IntArray(64) { index -> pattern[index] xor 0x00FFFFFF }
        val a = DuplicateRules.averageHash(pattern, 8, 8)
        val b = DuplicateRules.averageHash(almost, 8, 8)
        val c = DuplicateRules.averageHash(inverted, 8, 8)
        assertTrue(DuplicateRules.hamming(a, b) <= 6)
        assertTrue(DuplicateRules.hamming(a, c) > 6)
    }

    @Test
    fun nothingDeletesUntilTheUserPicks() {
        val ids = listOf(1L, 2L, 3L)
        assertTrue(DuplicateRules.idsToDelete(ids, emptySet()).isEmpty())
        assertEquals(listOf(2L), DuplicateRules.idsToDelete(ids, setOf(2L)))
        assertEquals(listOf(1L, 2L, 3L), DuplicateRules.idsToDelete(ids, setOf(1L, 2L, 3L)))
        assertEquals(listOf(1L, 2L), DuplicateRules.idsToDelete(listOf(1L, 2L), setOf(1L, 2L)))
    }

    @Test
    fun screenshotsOfTheSameAppAreNotTheSamePhoto() {
        val chrome = LongArray(64) { index -> if (index < 16) 0xFFFFFFFF.toInt().toLong() else 0xFF111111.toInt().toLong() }
        val a = IntArray(64) { chrome[it].toInt() }
        val b = a.copyOf()
        for (index in 16 until 64) b[index] = if (index % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF050505.toInt()
        val copy = a.copyOf()
        copy[20] = copy[20] xor 0x00080808
        assertFalse(
            DuplicateRules.looksSame(
                DuplicateRules.differenceHash(wide(a), 9, 8), DuplicateRules.averageHash(a, 8, 8),
                DuplicateRules.differenceHash(wide(b), 9, 8), DuplicateRules.averageHash(b, 8, 8)
            )
        )
        assertTrue(
            DuplicateRules.looksSame(
                DuplicateRules.differenceHash(wide(a), 9, 8), DuplicateRules.averageHash(a, 8, 8),
                DuplicateRules.differenceHash(wide(copy), 9, 8), DuplicateRules.averageHash(copy, 8, 8)
            )
        )
    }

    private fun wide(pixels: IntArray): IntArray {
        val out = IntArray(72)
        for (y in 0 until 8) {
            for (x in 0 until 9) out[y * 9 + x] = pixels[y * 8 + x.coerceAtMost(7)]
        }
        return out
    }
}
