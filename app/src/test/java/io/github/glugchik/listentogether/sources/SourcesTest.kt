package io.github.glugchik.listentogether.sources

import io.github.glugchik.listentogether.sources.StreamSelector.Candidate
import io.github.glugchik.listentogether.sources.StreamSelector.Delivery
import io.github.glugchik.listentogether.sources.StreamSelector.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackIdTest {
    @Test
    fun `разбор допустимых trackId`() {
        assertEquals(TrackId(MusicService.YOUTUBE, "dQw4w9WgXcQ"), TrackId.parse("yt:dQw4w9WgXcQ"))
        assertEquals(TrackId(MusicService.SOUNDCLOUD, "123456"), TrackId.parse("sc:123456"))
        assertEquals("yt:dQw4w9WgXcQ", TrackId.parse("yt:dQw4w9WgXcQ").toString())
    }

    @Test
    fun `ссылки и мусор не принимаются`() {
        for (bad in listOf("https://youtu.be/dQw4w9WgXcQ", "yt:short", "sc:abc", "xx:123", "", "yt:dQw4w9WgXcQ?x=1")) {
            assertNull(bad, TrackId.parse(bad))
        }
        assertNull(TrackId.youtube("../../etc"))
        assertNull(TrackId.soundcloud("12a"))
    }
}

class StreamSelectorTest {
    private fun c(i: Int, f: Format, d: Delivery, br: Int, orig: Boolean = true) = Candidate(i, f, d, br, orig)

    @Test
    fun `YouTube - выбирается m4a, а не webm, и не выше 160 кбит`() {
        val list = listOf(
            c(0, Format.WEBMA, Delivery.PROGRESSIVE, 160_000),
            c(1, Format.M4A, Delivery.PROGRESSIVE, 48_000),
            c(2, Format.M4A, Delivery.PROGRESSIVE, 128_000),
            c(3, Format.M4A, Delivery.PROGRESSIVE, 256_000),
        )
        assertEquals(2, StreamSelector.choose(list)!!.index)
    }

    @Test
    fun `дубляж на другом языке не выбирается`() {
        val list = listOf(
            c(0, Format.M4A, Delivery.PROGRESSIVE, 128_000, orig = false),
            c(1, Format.M4A, Delivery.PROGRESSIVE, 128_000, orig = true),
        )
        assertEquals(1, StreamSelector.choose(list)!!.index)
    }

    @Test
    fun `обычный файл лучше HLS, но если есть только HLS - берём его`() {
        assertEquals(1, StreamSelector.choose(listOf(c(0, Format.M4A, Delivery.HLS, 128_000), c(1, Format.MP3, Delivery.PROGRESSIVE, 128_000)))!!.index)
        assertEquals(0, StreamSelector.choose(listOf(c(0, Format.OPUS, Delivery.HLS, 64_000), c(1, Format.M4A, Delivery.OTHER, 128_000)))!!.index)
    }

    @Test
    fun `выбор одинаковый при любом порядке - важно для синхронизации`() {
        val list = listOf(
            c(0, Format.M4A, Delivery.PROGRESSIVE, 128_000),
            c(1, Format.OPUS, Delivery.PROGRESSIVE, 160_000),
            c(2, Format.M4A, Delivery.HLS, 128_000),
        )
        val a = StreamSelector.choose(list)!!
        val b = StreamSelector.choose(list.reversed())!!
        assertEquals(a, b)
    }

    @Test
    fun `нет подходящих - null`() {
        assertNull(StreamSelector.choose(emptyList()))
        assertNull(StreamSelector.choose(listOf(c(0, Format.M4A, Delivery.OTHER, 1))))
    }
}
