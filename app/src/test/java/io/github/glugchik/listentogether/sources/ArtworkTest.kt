package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkTest {
    @Test
    fun `разрешены только https-картинки YouTube и SoundCloud`() {
        assertTrue(Artwork.isAllowed("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
        assertTrue(Artwork.isAllowed("https://i1.sndcdn.com/artworks-abc-t500x500.jpg"))
        assertTrue(Artwork.isAllowed("https://lh3.googleusercontent.com/abc=w544-h544"))
        assertTrue(Artwork.isAllowed("https://yt3.googleusercontent.com/abc=w120-h120"))
        assertFalse(Artwork.isAllowed("https://drive.googleusercontent.com/x"))
        assertFalse(Artwork.isAllowed("http://i.ytimg.com/vi/x/hqdefault.jpg"))
        assertFalse(Artwork.isAllowed("https://evil.example/i.ytimg.com.jpg"))
        assertFalse(Artwork.isAllowed("https://i.ytimg.com.evil.example/x.jpg"))
        assertFalse(Artwork.isAllowed("https://notsndcdn.com/x.jpg"))
        assertFalse(Artwork.isAllowed("file:///sdcard/x.jpg"))
        assertFalse(Artwork.isAllowed("javascript:alert(1)"))
        assertFalse(Artwork.isAllowed(null))
    }

    @Test
    fun `обложка YouTube строится из videoId`() {
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", Artwork.forTrackId("yt:dQw4w9WgXcQ"))
        assertNull(Artwork.forTrackId("sc:123"))
        assertNull(Artwork.forTrackId(TestTrack.TRACK_ID))
        assertNull(Artwork.forTrackId("https://youtu.be/dQw4w9WgXcQ"))
    }
}
