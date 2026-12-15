package io.github.glugchik.listentogether.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteTest {
    private fun t(id: String, title: String, artist: String?) = TasteTrack("yt:${id.padEnd(11, 'x')}", title, artist)

    @Test fun commonSongsFirstThenCommonArtistsThenRoundRobin() {
        val shared = t("shared", "Numb", "Linkin Park")
        val me = listOf(t("a1", "A1", "Me Artist"), shared, t("lp1", "In the End", "Linkin Park"), t("a2", "A2", "Me Artist"))
        val friend = listOf(t("b1", "B1", "Friend Artist"), t("lp2", "Faint", "Linkin Park"), shared.copy(trackId = "yt:otherIdxxx"), t("b2", "B2", "Friend Artist"))
        val mix = Taste.mix(mapOf("me" to me, "fr" to friend))
        assertEquals("Numb", mix[0].title) // одна и та же песня (разные видео) — первой и один раз
        assertEquals(setOf("In the End", "Faint"), mix.subList(1, 3).map { it.title }.toSet())
        assertEquals(listOf("A1", "B1", "A2", "B2"), mix.drop(3).map { it.title })
        assertEquals(mix.size, mix.distinctBy { it.title }.size)
    }

    @Test fun respectsExcludeAndSize() {
        val list = (1..20).map { t("s$it", "S$it", "X") }
        val mix = Taste.mix(mapOf("a" to list), exclude = setOf(list[0].trackId), size = 5)
        assertEquals(5, mix.size)
        assertTrue(mix.none { it.trackId == list[0].trackId })
    }

    @Test fun cleanDropsBadAndCuts() {
        val c = Taste.clean(listOf(
            TasteTrack("https://evil", "x"),
            TasteTrack("yt:FGBhQbmPwH8", "‮" + "я".repeat(100), "a".repeat(80)),
        ) + (1..20).map { t("n$it", "N$it", null) })
        assertEquals(Taste.MAX_TRACKS, c.size)
        assertEquals(60, c[0].title.length)
        assertEquals(40, c[0].artist!!.length)
    }
}
