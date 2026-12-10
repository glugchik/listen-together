package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistImportTest {
    @Test
    fun `ссылки Spotify и SoundCloud`() {
        assertEquals(ImportSource.Spotify("playlist", "37i9dQZF1DXcBWIGoYBM5M"), ImportLinks.parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals(ImportSource.Spotify("album", "4m2880jivSbbyEGAKfITCa"), ImportLinks.parse("Слушай: https://open.spotify.com/intl-ru/album/4m2880jivSbbyEGAKfITCa"))
        assertEquals(ImportSource.SoundCloud("https://soundcloud.com/poshlayamolly/sets/paycheck", false), ImportLinks.parse("https://soundcloud.com/poshlayamolly/sets/paycheck"))
        assertEquals(ImportSource.SoundCloud("https://soundcloud.com/someone", true), ImportLinks.parse("https://m.soundcloud.com/someone/likes"))
        assertEquals(ImportSource.Short("https://spotify.link/AbCdEf123"), ImportLinks.parse("https://spotify.link/AbCdEf123"))
    }

    @Test
    fun `чужие и кривые ссылки не принимаем`() {
        assertNull(ImportLinks.parse("https://open.spotify.com.evil.example/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(ImportLinks.parse("http://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(ImportLinks.parse("https://open.spotify.com/track/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(ImportLinks.parse("https://open.spotify.com/playlist/short"))
        assertNull(ImportLinks.parse("https://soundcloud.com/poshlayamolly"))
        assertNull(ImportLinks.parse("https://evil.example/sets/x"))
        assertNull(ImportLinks.parse("просто текст"))
    }

    @Test
    fun `разбор страницы Spotify`() {
        val html = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"type":"playlist","name":"Мой плейлист",
            "trackList":[{"title":"Digital Love","subtitle":"Daft Punk","duration":301000},{"title":"","subtitle":"x"},{"title":"Song","subtitle":"A, B","duration":-5}]}}}}}}</script></html>"""
        val (name, tracks) = SpotifyEmbed.parse(html)!!
        assertEquals("Мой плейлист", name)
        assertEquals(listOf(ForeignTrack("Digital Love", "Daft Punk", 301000), ForeignTrack("Song", "A, B", null)), tracks)
        assertNull(SpotifyEmbed.parse("<html>нет данных</html>"))
    }

    @Test
    fun `подбор песни на YouTube - длительность и название`() {
        fun r(t: String, a: String, d: Long) = SearchResult(MusicService.YOUTUBE, "https://music.youtube.com/watch?v=$t", t, a, d)
        val want = ForeignTrack("Digital Love", "Daft Punk", 301_000)
        val live = r("Digital Love (Live)", "Daft Punk", 420_000)
        val other = r("Other Song", "Daft Punk", 300_000)
        val right = r("Digital Love", "Daft Punk", 301_500)
        assertEquals(right, TrackMatcher.best(listOf(live, other, right), want))
        assertNull(TrackMatcher.best(listOf(live, other), want))
    }
}
