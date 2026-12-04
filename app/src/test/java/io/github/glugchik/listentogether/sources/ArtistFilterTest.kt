package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistFilterTest {
    private fun c(name: String, url: String, followers: Long, tracks: Long, verified: Boolean = false) =
        ArtistCandidate(ArtistRef(MusicService.SOUNDCLOUD, "https://soundcloud.com/$url", name), followers, tracks, verified)

    @Test
    fun `есть галочка - показываем только настоящего артиста`() {
        // так SoundCloud отвечает на «пошлая молли»: один настоящий и куча однофамильцев
        val found = listOf(
            c("ПОШЛАЯ МОЛЛИ", "poshlayamolly", 232_379, 0, verified = true),
            c("Пошлая Молли", "poshlaymolliii", 10_425, 35),
            c("Пошлая Молли", "milana", 209, 1),
            c("Пошлая Молли", "milena", 449, 4),
            c("Пошлая Молли", "poshlaiamolli", 4, 36),
        )
        val picked = ArtistFilter.pickReal(found, limit = 5)
        assertEquals(listOf("https://soundcloud.com/poshlayamolly"), picked.map { it.url })
        assertTrue(picked.single().verified)
    }

    @Test
    fun `без галочки - только крупные аккаунты с треками`() {
        val found = listOf(
            c("Small", "small", 12, 3),
            c("Big", "big", 50_000, 20),
            c("Middle", "mid", 3_000, 5),
            c("No tracks", "empty", 90_000, 0),
        )
        assertEquals(listOf("big", "mid"), ArtistFilter.pickReal(found, 5).map { it.url.substringAfterLast('/') })
    }

    @Test
    fun `совсем никого крупного - один самый заметный`() {
        val found = listOf(c("A", "a", 5, 1), c("B", "b", 40, 2))
        assertEquals(listOf("b"), ArtistFilter.pickReal(found, 5).map { it.url.substringAfterLast('/') })
        assertTrue(ArtistFilter.pickReal(emptyList(), 5).isEmpty())
    }
}
