package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareLinksTest {
    private val yt = SharedLink.YouTube("dQw4w9WgXcQ")

    @Test
    fun `ссылки YouTube и YouTube Music`() {
        assertEquals(yt, ShareLinks.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(yt, ShareLinks.parse("https://youtube.com/watch?v=dQw4w9WgXcQ&t=42s&si=abc"))
        assertEquals(yt, ShareLinks.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=xyz"))
        assertEquals(yt, ShareLinks.parse("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertEquals(yt, ShareLinks.parse("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals(yt, ShareLinks.parse("https://youtube.com/shorts/dQw4w9WgXcQ"))
        // текст вокруг ссылки, как присылает приложение YouTube
        assertEquals(yt, ShareLinks.parse("Посмотри это видео: https://youtu.be/dQw4w9WgXcQ."))
    }

    @Test
    fun `ссылки SoundCloud`() {
        assertEquals(SharedLink.SoundCloud("https://soundcloud.com/artist-name/track_name"), ShareLinks.parse("https://soundcloud.com/artist-name/track_name?utm_source=x"))
        assertEquals(SharedLink.SoundCloud("https://soundcloud.com/artist/track"), ShareLinks.parse("Listen: https://m.soundcloud.com/artist/track"))
        assertEquals(SharedLink.SoundCloud("https://on.soundcloud.com/AbC123"), ShareLinks.parse("https://on.soundcloud.com/AbC123"))
    }

    @Test
    fun `чужие и опасные ссылки отклоняются`() {
        for (bad in listOf(
            null,
            "",
            "просто текст",
            "https://evil.example/watch?v=dQw4w9WgXcQ",
            "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ",
            "https://user@youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtube.com:8080/watch?v=dQw4w9WgXcQ",
            "javascript:alert(1)",
            "file:///sdcard/x",
            "https://www.youtube.com/watch?v=short",
            "https://www.youtube.com/playlist?list=PL123",
            "https://www.youtube.com/@channel",
            "https://soundcloud.com/artist",
            "https://soundcloud.com/artist/sets/playlist",
            "https://soundcloud.com/artist/likes",
            "https://soundcloud.com/../../etc/passwd",
            "https://on.soundcloud.com/a/b",
            "x".repeat(3000),
        )) {
            assertNull(bad?.take(60), ShareLinks.parse(bad))
        }
    }
}
