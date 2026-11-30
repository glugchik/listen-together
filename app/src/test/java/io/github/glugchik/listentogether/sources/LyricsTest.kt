package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test
    fun `разбор LRC - время, несколько отметок, метаданные`() {
        val lrc = """
            [ar:Daft Punk]
            [ti:One More Time]
            [00:01.50]One more time
            [00:05.00][00:20.00]We're gonna celebrate
            [00:10.123]Oh yeah
            [00:12]
            просто строка без времени
        """.trimIndent()
        val lines = LrcParser.parse(lrc)
        assertEquals(listOf(1_500L, 5_000L, 10_123L, 12_000L, 20_000L), lines.map { it.timeMs })
        assertEquals("We're gonna celebrate", lines[1].text)
        assertEquals("We're gonna celebrate", lines[4].text)
        assertEquals("", lines[3].text) // пауза в тексте
    }

    @Test
    fun `сдвиг offset`() {
        val lines = LrcParser.parse("[offset:+500]\n[00:02.00]a")
        assertEquals(1_500L, lines.single().timeMs)
    }

    @Test
    fun `какая строка звучит сейчас`() {
        val l = Lyrics(synced = LrcParser.parse("[00:01.00]a\n[00:05.00]b\n[00:09.00]c"))
        assertEquals(-1, l.lineAt(500))
        assertEquals(0, l.lineAt(1_000))
        assertEquals(1, l.lineAt(8_999))
        assertEquals(2, l.lineAt(60_000))
    }

    @Test
    fun `мусор не роняет разбор`() {
        assertTrue(LrcParser.parse("<script>alert(1)</script>\n[99:99.99]x\n[a:b]").isEmpty())
    }

    @Test
    fun `чистка названия для поиска текста`() {
        assertEquals("One More Time", LyricsQuery.cleanTitle("Daft Punk - One More Time (Official Video)", "Daft Punk"))
        assertEquals("Get Lucky", LyricsQuery.cleanTitle("Get Lucky (feat. Pharrell Williams)", "Daft Punk"))
        assertEquals("Кукла колдуна", LyricsQuery.cleanTitle("Король и Шут - Кукла колдуна [Official Audio]", "Король и Шут"))
        assertEquals("Instant Crush", LyricsQuery.cleanTitle("Instant Crush (feat. Julian Casablancas)", "Daft Punk"))
        assertEquals("Daft Punk", LyricsQuery.cleanArtist("Daft Punk, Pharrell Williams & Nile Rodgers"))
    }
}
