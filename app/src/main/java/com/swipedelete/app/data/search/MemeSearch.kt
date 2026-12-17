package com.swipedelete.app.data.search

import java.text.Normalizer

private val marks = Regex("\\p{M}+")
private val punctuation = Regex("[^\\p{L}\\p{N}\\p{So}]+")
private val joinedNames = Regex("\\b(iron|spider|bat|super)\\s+man\\b")
private val videoWords = setOf("video", "videolar", "videosu", "videosunu", "klip", "klibi")
private val photoWords = setOf("foto", "fotograf", "fotograflar", "fotografi", "resim", "gorsel")
private val fillers = setOf(
    "ve", "ile", "ya", "bir", "gibi", "o", "su", "bu", "hani", "olan", "vardi",
    "in", "un", "nin", "nun", "ki", "da", "de", "eklenmis", "takilmis", "yerlestirilmis",
    "yerine", "kafasi", "kafasini", "yuzu", "yuzunu", "konulmus", "koymuslar",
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
            val found = when {
                term in text.tags -> Source.TAG
                term in text.name -> Source.FILE
                term in text.caption -> Source.CAPTION
                term in text.scene -> Source.SCENE
                else -> continue
            }
            hits++
            // A missing name should still leave the scene as a possible lead.
            weight += when (found) {
                Source.TAG -> 4
                Source.FILE -> 3
                Source.CAPTION -> 2
                else -> 1
            }
            if (source == Source.NONE || found.ordinal > source.ordinal) source = found
        }
        if (hits == 0) return null
        return Match(hits * 100 + weight, source, hits < terms.size)
    }
}
