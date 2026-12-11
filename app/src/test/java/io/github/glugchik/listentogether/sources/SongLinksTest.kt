package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongLinksTest {
    private val host = "https://listen-together-ywnb.onrender.com"

    @Test fun youtubeRoundTrip() {
        val link = SongLinks.linkFor("yt:FGBhQbmPwH8", "One More Time", "Daft Punk")!!
        assertEquals("$host/t/yt/FGBhQbmPwH8?t=One%20More%20Time&a=Daft%20Punk", link)
        assertEquals(SongLink("yt:FGBhQbmPwH8", "One More Time", "Daft Punk", null), SongLinks.parse(link))
    }

    @Test fun soundcloudWithArtworkAndPage() {
        val link = SongLinks.linkFor("sc:123", "Песня", "пошлая молли",
            "https://i1.sndcdn.com/artworks-abc_1-t500x500.jpg", "https://soundcloud.com/user/some-song")!!
        assertEquals("$host/t/sc/123?t=%D0%9F%D0%B5%D1%81%D0%BD%D1%8F&a=%D0%BF%D0%BE%D1%88%D0%BB%D0%B0%D1%8F%20%D0%BC%D0%BE%D0%BB%D0%BB%D0%B8&c=artworks-abc_1-t500x500.jpg&p=user%2Fsome-song", link)
        val parsed = SongLinks.parse(link)!!
        assertEquals("sc:123", parsed.trackId)
        assertEquals("пошлая молли", parsed.artist)
        assertEquals("https://i1.sndcdn.com/artworks-abc_1-t500x500.jpg", parsed.artworkUrl)
    }

    @Test fun appSchemeFromPageButton() {
        assertEquals("yt:FGBhQbmPwH8", SongLinks.parse("unison://t/yt/FGBhQbmPwH8?t=A+B")!!.trackId)
        assertEquals("A B", SongLinks.parse("unison://t/yt/FGBhQbmPwH8?t=A+B")!!.title)
    }

    @Test fun findInSharedText() {
        assertEquals("yt:FGBhQbmPwH8", SongLinks.findIn("One More Time — Daft Punk\n$host/t/yt/FGBhQbmPwH8?t=x")!!.trackId)
    }

    @Test fun rejectsForeignAndBroken() {
        listOf(
            "https://evil.com/t/yt/FGBhQbmPwH8",
            "http://listen-together-ywnb.onrender.com/t/yt/FGBhQbmPwH8",
            "$host/t/yt/short",
            "$host/t/sc/abc",
            "$host/t/xx/123",
            "$host:8443/t/yt/FGBhQbmPwH8",
            "https://user@listen-together-ywnb.onrender.com/t/yt/FGBhQbmPwH8",
            "$host/join/ABC234",
            null,
        ).forEach { assertNull(it, SongLinks.parse(it)) }
    }

    @Test fun cleansTextAndArtwork() {
        val p = SongLinks.parse("$host/t/sc/1?t=%E2%80%AEevil%0A%20x&a=${"б".repeat(300)}&c=https%3A%2F%2Fevil.com%2Fa.jpg")!!
        assertEquals("evil x", p.title)
        assertEquals(100, p.artist!!.length)
        assertNull(p.artworkUrl)
        assertNull(SongLinks.parse("$host/t/yt/FGBhQbmPwH8?c=artworks-a.jpg")!!.artworkUrl)
    }
}
