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

    // Дорожки YouTube: 251/250/249 — Opus (webm), 140/139 — AAC (m4a).
    private val youtube = listOf(
        c(0, Format.M4A, Delivery.PROGRESSIVE, 129_000), // 140
        c(1, Format.M4A, Delivery.PROGRESSIVE, 48_000), // 139
        c(2, Format.OPUS, Delivery.PROGRESSIVE, 52_000), // 249
        c(3, Format.OPUS, Delivery.PROGRESSIVE, 68_000), // 250
        c(4, Format.OPUS, Delivery.PROGRESSIVE, 141_000), // 251
    )

    @Test
    fun `YouTube - высокое качество - Opus 160, а не AAC 128`() {
        assertEquals(4, StreamSelector.choose(youtube, StreamSelector.Quality.HIGH)!!.index)
    }

    @Test
    fun `YouTube - экономия трафика - Opus около 70`() {
        assertEquals(3, StreamSelector.choose(youtube, StreamSelector.Quality.SAVER)!!.index)
    }

    @Test
    fun `слишком большой битрейт не берём, если есть из чего выбрать`() {
        val list = listOf(c(0, Format.M4A, Delivery.PROGRESSIVE, 256_000), c(1, Format.M4A, Delivery.PROGRESSIVE, 128_000))
        assertEquals(1, StreamSelector.choose(list)!!.index)
    }

    @Test
    fun `SoundCloud - обычный MP3 лучше HLS (точнее перемотка)`() {
        val list = listOf(
            c(0, Format.M4A, Delivery.HLS, 160_000),
            c(1, Format.OPUS, Delivery.HLS, 64_000),
            c(2, Format.MP3, Delivery.PROGRESSIVE, 128_000),
        )
        assertEquals(2, StreamSelector.choose(list)!!.index)
        // только HLS — берём лучший по звучанию: AAC 160
        assertEquals(0, StreamSelector.choose(list.take(2))!!.index)
    }

    @Test
    fun `подпись формата`() {
        assertEquals("Opus · 141 кбит/с", StreamSelector.label(youtube[4]))
        assertEquals("MP3", StreamSelector.label(c(0, Format.MP3, Delivery.PROGRESSIVE, 0)))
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
        for (q in StreamSelector.Quality.entries) {
            val a = StreamSelector.choose(youtube, q)!!
            val b = StreamSelector.choose(youtube.reversed(), q)!!
            val c2 = StreamSelector.choose(youtube.shuffled(kotlin.random.Random(7)), q)!!
            assertEquals(a, b)
            assertEquals(a, c2)
        }
    }

    @Test
    fun `нет подходящих - null`() {
        assertNull(StreamSelector.choose(emptyList()))
        assertNull(StreamSelector.choose(listOf(c(0, Format.M4A, Delivery.OTHER, 1))))
    }
}
