package com.swipedelete.app.data.search

import org.junit.Assert.*
import org.junit.Test

class MemeSearchTest {
    private val query = MemeQuery("Ironman yerine kafası konulmuş İsmail Kartal videosunu arıyorum", emptySet())

    @Test fun combinesCluesAndRanksCompleteHitsFirst() {
        val record = SearchText("vid 100", "ismail kartal", scene = "ironman zirh")
        val full = requireNotNull(query.match(record, true))
        val partial = requireNotNull(query.match(record.copy(tags = ""), true))
        assertFalse(full.partial)
        assertTrue(partial.partial)
        assertTrue(full.score > partial.score)
        assertNull(query.match(record, false))
        assertNull(query.match(SearchText("video 123", "futbol"), true))
    }

    @Test fun captionCanIdentifyAnUnlabelledClip() {
        val text = SearchText("vid 020", "", normalize("İSMAİL KARTAL\nIRON-MAN"))
        val match = requireNotNull(query.match(text, true))
        assertFalse(match.partial)
        assertEquals(Source.CAPTION, match.source)
    }

    @Test fun accentsAndWordOrderAreOptional() {
        assertEquals("isik cagri goruntu", normalize("IŞIK_Çağrı.Görüntü"))
        val text = SearchText("img 321", normalize("İsmail Kartal"))
        assertFalse(requireNotNull(MemeQuery("KARTAL ismail", emptySet()).match(text, false)).partial)
    }

    @Test fun filtersCombineWithQuery() {
        val text = SearchText("whatsapp", "komik", "gol")
        assertNotNull(MemeQuery("gol", setOf("WhatsApp")).match(text, true))
        assertNull(MemeQuery("gol", setOf("Telegram")).match(text, true))
        assertNull(MemeQuery("fotoğraf", emptySet()).match(text, true))
        assertNotNull(MemeQuery("", emptySet()).match(text, false))
    }

    @Test fun unsupportedPunctuationDoesNotMatchWholeLibrary() {
        assertNull(MemeQuery("...", emptySet()).match(SearchText("img", ""), false))
    }

    @Test fun emojiTagsRemainSearchable() {
        val filter = MemeQuery("", setOf("😂"))
        assertNotNull(filter.match(SearchText("img", normalize("😂")), false))
        assertNull(filter.match(SearchText("img", ""), false))
    }

    @Test fun misspellingsRankBelowLiteralMatches() {
        val q = MemeQuery("ismaill kartla videosunda", emptySet())
        val hit = requireNotNull(q.match(SearchText("", "ismail kartal"), true))
        assertFalse(hit.partial)
        assertTrue(hit.score < requireNotNull(q.match(SearchText("", "ismaill kartla"), true)).score)
        assertNull(q.match(SearchText("", "ismail kartal"), false))
    }
    @Test fun shortWordsAndSceneHints() {
        assertNull(MemeQuery("at", emptySet()).match(SearchText("katalog", ""),false))
        assertNotNull(MemeQuery("gülüyor",emptySet()).match(SearchText("","",scene="kahkaha"),true))
    }
}
