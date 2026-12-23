package com.swipedelete.app.ui.duplicates

import com.swipedelete.app.data.model.MediaItem

object DuplicateRules {

    /**
     * Yalnızca kullanıcının işaretlediği kopyalar silinir.
     * Grubun tamamı seçildiyse hepsi silinir; hiçbiri seçili değilse dokunulmaz.
     */
    fun idsToDelete(ids: List<Long>, selectedIds: Set<Long>): List<Long> {
        if (ids.isEmpty() || selectedIds.isEmpty()) return emptyList()
        return ids.filter { it in selectedIds }
    }

    fun itemsToDelete(items: List<MediaItem>, selectedIds: Set<Long>): List<MediaItem> {
        val keep = idsToDelete(items.map { it.id }, selectedIds).toSet()
        return items.filter { it.id in keep }
    }

    fun savingsBytes(sizes: List<Long>): Long {
        if (sizes.isEmpty()) return 0L
        return sizes.sum() - (sizes.maxOrNull() ?: 0L)
    }

    fun selectedSavings(items: List<MediaItem>, selectedIds: Set<Long>): Long =
        itemsToDelete(items, selectedIds).sumOf { it.size }

    /** 8x8 gri ortalama hash. Benzer gorselleri ayni grupta toplar. */
    fun averageHash(pixels: IntArray, width: Int, height: Int): Long {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return 0L
        val sample = 8
        val gray = DoubleArray(sample * sample)
        var sum = 0.0
        for (y in 0 until sample) {
            val sy = ((y + 0.5) * height / sample).toInt().coerceIn(0, height - 1)
            for (x in 0 until sample) {
                val sx = ((x + 0.5) * width / sample).toInt().coerceIn(0, width - 1)
                val c = pixels[sy * width + sx]
                val g = ((c shr 16 and 0xFF) * 0.299 +
                    (c shr 8 and 0xFF) * 0.587 +
                    (c and 0xFF) * 0.114)
                gray[y * sample + x] = g
                sum += g
            }
        }
        val avg = sum / gray.size
        var hash = 0L
        gray.forEachIndexed { index, value ->
            if (value >= avg) hash = hash or (1L shl index)
        }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** 9x8 fark hash'i. Ortalama hash'e göre kırpma ve parlaklık değişimine daha dayanıklı. */
    fun differenceHash(pixels: IntArray, width: Int, height: Int): Long {
        if (width < 9 || height < 8 || pixels.size < width * height) return 0L
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val left = gray(pixels[y * width + x])
                val right = gray(pixels[y * width + x + 1])
                if (left > right) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    private fun gray(c: Int): Int =
        ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    fun combine(a: Long, b: Long): Long = a xor (b * 0x9E3779B97F4A7C15uL.toLong())

    /**
     * İki görsel gerçekten aynı kopya mı? Twitter gibi aynı arayüzün
     * ekran görüntüleri tek hash'e düşer; ikisinin de yakın olması şart.
     */
    fun looksSame(hashA: Long, auxA: Long, hashB: Long, auxB: Long): Boolean {
        val dHash = hamming(hashA, hashB)
        val aHash = hamming(auxA, auxB)
        if (dHash > 6 || aHash > 8) return false
        return dHash + aHash <= 10
    }

    // Seven disjoint bands guarantee at least one exact band for <=6 bit changes.
    fun bands(hash: Long): IntArray = IntArray(7) { i ->
        (i shl 10) or ((hash ushr (i * 9)).toInt() and (if (i == 6) 1023 else 511))
    }

    data class Sample(val edges: Long, val tone: Long, val pixels: IntArray)

    fun similar(a: Sample, b: Sample): Boolean {
        if (!looksSame(a.edges, a.tone, b.edges, b.tone)) return false
        if (a.pixels.size != 64 || b.pixels.size != 64) return false
        var sum = 0
        var outliers = 0
        for (i in a.pixels.indices) {
            val x = a.pixels[i]
            val y = b.pixels[i]
            val delta = kotlin.math.abs((x and 255) - (y and 255)) +
                kotlin.math.abs(((x ushr 8) and 255) - ((y ushr 8) and 255)) +
                kotlin.math.abs(((x ushr 16) and 255) - ((y ushr 16) and 255))
            sum += delta
            if (delta > 120 && ++outliers > 3) return false
        }
        return sum <= 64 * 3 * 15
    }

    fun nearDuration(msA: Long, msB: Long): Boolean {
        val length = minOf(msA, msB)
        return length > 0 && kotlin.math.abs(msA - msB) <= (length / 8).coerceIn(150L, 1400L)
    }

    // Fixed offsets from both ends survive a cut at either end of a clip.
    // The other two samples check different parts of the action.
    fun videoTimesUs(durationMs: Long): LongArray {
        val edge = minOf(750_000L, durationMs * 150)
        return longArrayOf(edge, durationMs * 1000 - edge, durationMs * 400, durationMs * 650)
    }

    // Three of four must match. Two rejected probes already rule out a pair.
    fun possibleVideo(a: List<Sample>, b: List<Sample>, msA: Long, msB: Long): Boolean =
        nearDuration(msA, msB) && a.size >= 2 && b.size >= 2 &&
            (similar(a[0], b[0]) || similar(a[1], b[1]))

    fun similarVideo(a: List<Sample>, b: List<Sample>, msA: Long, msB: Long): Boolean {
        if (!nearDuration(msA, msB)) return false
        return a.size == 4 && b.size == 4 && a.indices.count { similar(a[it], b[it]) } >= 3
    }
}
