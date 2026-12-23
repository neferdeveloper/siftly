package com.swipedelete.app.data.search

import java.text.Normalizer

private val marks = Regex("\\p{M}+")
private val punctuation = Regex("[^\\p{L}\\p{N}\\p{So}]+")
private val joinedNames = Regex("\\b(iron|spider|bat|super)\\s+man\\b")
private val videoWords = setOf("video", "videolar", "videosu", "videosunu", "klip", "klibi", "videoda", "videoyu", "videosunda", "videonun")
private val photoWords = setOf("foto", "fotograf", "fotograflar", "fotografi", "fotografta", "fotografini", "resim", "gorsel")
private val fillers = setOf(
    "ve", "ile", "ya", "bir", "gibi", "o", "su", "bu", "hani", "olan", "vardi",
    "in", "un", "nin", "nun", "ki", "da", "de", "eklenmis", "takilmis", "yerlestirilmis",
    "hatirliyorum", "oldugu", "tane", "su", "sey", "sahnesi", "koyulmus", "yerine", "kafasi", "kafasini", "yuzu", "yuzunu", "konulmus", "koymuslar",
    "koyulmus", "montaj", "editi", "ariyorum", "bulamiyorum", "ama", "bul", "meme", "mizah"
)

internal fun normalize(text: String): String {
    if (text.isBlank()) return ""
    val lower = text.lowercase().replace('ı', 'i')
    val plain = marks.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
    val words = punctuation.replace(plain, " ").trim()
    return joinedNames.replace(words, "$1man")
}

internal data class SearchText(
    val name: String,
    val tags: String,
    val caption: String = "",
    val scene: String = ""
) {
    fun contains(term: String) = name.contains(term) || tags.contains(term) ||
        caption.contains(term) || scene.contains(term)
}

internal enum class Source { TAG, FILE, CAPTION, SCENE, NONE }
internal data class Match(val score: Int, val source: Source, val partial: Boolean = false)

private val related = mapOf(
    "guluyor" to "kahkaha", "gulen" to "kahkaha", "gulme" to "kahkaha",
    "agliyor" to "aglamak", "aglayan" to "aglamak", "kizgin" to "ofkeli",
    "bagiran" to "sinirli", "sasirmis" to "saskin", "tribunde" to "tribun",
    "stad" to "stadyum", "futbolcu" to "futbol", "gol" to "futbol",
    "zirhli" to "zirh", "otomobil" to "araba", "kediyle" to "kedi"
)

private fun String.termHit(word: String): Boolean {
    if (word.length >= 4) return contains(word)
    var start = indexOf(word)
    while (start >= 0) {
        val end = start + word.length
        if ((start == 0 || this[start-1] == ' ') && (end == length || this[end] == ' ')) return true
        start = indexOf(word, start + 1)
    }
    return false
}

// One insertion, omission, replacement or transposition, without building a word list.
private fun String.nearWord(term: String): Boolean {
    if (term.length !in 5..28) return false
    var start = 0
    while (start < length) {
        val end = indexOf(' ', start).let { if (it < 0) length else it }
        val n = end - start
        if (n >= 4 && kotlin.math.abs(n - term.length) <= 1) {
            var i = 0
            while (i < minOf(n, term.length) && this[start+i] == term[i]) i++
            if (i == minOf(n,term.length)) return true
            val a = i + if (n >= term.length) 1 else 0
            val b = i + if (n <= term.length) 1 else 0
            if (regionMatches(start+a,term,b,n-a)) return true
            if (n == term.length && i+1 < n && this[start+i] == term[i+1] &&
                this[start+i+1] == term[i] && regionMatches(start+i+2,term,i+2,n-i-2)) return true
        }
        start = end+1
    }
    return false
}

internal class MemeQuery(raw: String, tags: Set<String>) {
    private val words = normalize(raw).split(' ').filter { it.isNotEmpty() }
    private val video = words.any { it in videoWords }
    private val photo = words.any { it in photoWords }
    private val content = words.filterNot { it in videoWords || it in photoWords }
    private val terms = content.filterNot { it in fillers }.ifEmpty { content }.distinct().take(16)
    private val filters = tags.map(::normalize).filter(String::isNotBlank)
    private val invalid = raw.isNotBlank() && words.isEmpty()
    private val browse = Match(0, Source.NONE)

    fun match(text: SearchText, isVideo: Boolean): Match? {
        if (invalid || (video != photo && video != isVideo)) return null
        if (filters.isNotEmpty() && filters.none(text::contains)) return null
        if (terms.isEmpty()) return browse
        var hits = 0
        var weight = 0
        var source = Source.NONE
        for (term in terms) {
            val synonym = related[term]
            var approximate = false
            val found = when {
                text.tags.termHit(term) -> Source.TAG
                text.name.termHit(term) -> Source.FILE
                text.caption.termHit(term) -> Source.CAPTION
                text.scene.termHit(term) -> Source.SCENE
                else -> {
                    approximate = true
                    when {
                        text.tags.nearWord(term) -> Source.TAG
                        text.name.nearWord(term) -> Source.FILE
                        text.caption.nearWord(term) -> Source.CAPTION
                        synonym != null && text.scene.termHit(synonym) -> Source.SCENE
                        else -> continue
                    }
                }
            }
            hits++
            // A missing name should still leave the scene as a possible lead.
            weight += if (approximate) 1 else 4 + when (found) {
                Source.TAG -> 4
                Source.FILE -> 3
                Source.CAPTION -> 2
                else -> 1
            }
            if (source == Source.NONE || found.ordinal < source.ordinal) source = found
        }
        if (hits == 0) return null
        return Match(hits * 200 + weight, source, hits < terms.size)
    }
}
