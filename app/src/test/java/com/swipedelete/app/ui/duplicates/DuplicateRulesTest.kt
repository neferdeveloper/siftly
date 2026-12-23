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

    @Test fun bandsPreserveCandidatesEvenWhenHighBitsChange() {
        val a = DuplicateRules.bands(0L)
        val b = DuplicateRules.bands(Long.MIN_VALUE or 127L.shl(5).and(31L.shl(5)))
        assertTrue(a.any { it in b })
    }
    @Test fun trimmedClipCanMatchAtEitherEndButOneCommonFrameIsNotEnough() {
        assertTrue(DuplicateRules.nearDuration(11_000, 12_000))
        assertFalse(DuplicateRules.nearDuration(11_000, 13_000))
        val short = DuplicateRules.videoTimesUs(11_000)
        val long = DuplicateRules.videoTimesUs(12_000)
        assertEquals(short[0], long[0])
        assertEquals(short[1] + 1_000_000, long[1])
        val a = DuplicateRules.Sample(0, 0, IntArray(64))
        val b = DuplicateRules.Sample(0, 0, IntArray(64) { 0xffffff })
        val clip = listOf(a, b, a, b)
        assertTrue(DuplicateRules.similarVideo(clip, clip, 11_000, 12_000))
        assertFalse(DuplicateRules.similarVideo(clip, listOf(a, a, b, a), 11_000, 12_000))
    }

    @Test fun colorsAndFrameOrderMatter() {
        val red = DuplicateRules.Sample(0,0,IntArray(64) { 0xff0000 })
        val blue = DuplicateRules.Sample(0,0,IntArray(64) { 255 })
        assertFalse(DuplicateRules.similar(red, blue))
        val clip = listOf(red,red,blue,blue)
        assertFalse(DuplicateRules.possibleVideo(clip,clip.reversed(),5000,5000))
        assertTrue(DuplicateRules.possibleVideo(clip,listOf(blue,red),5000,5000))
        assertFalse(DuplicateRules.similarVideo(clip,clip.reversed(),5000,5000))
        assertFalse(DuplicateRules.similarVideo(clip,clip,5000,7000))
        assertTrue(DuplicateRules.similarVideo(clip,listOf(red,blue,blue,blue),5000,5100))
    }
}
