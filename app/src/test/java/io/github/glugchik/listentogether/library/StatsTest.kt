package io.github.glugchik.listentogether.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {
    private val a = SavedTrack("yt:AAAAAAAAAAA", "Song A", "Artist X")
    private val b = SavedTrack("yt:BBBBBBBBBBB", "Song B", "Artist X")
    private val c = SavedTrack("yt:CCCCCCCCCCC", "Song C", "Artist Y")
    private val today = 20_000L

    private fun listen(s: Stats, t: SavedTrack, day: Long, seconds: Int) {
        var heard = 0L
        repeat(seconds / 5) {
            heard += 5_000
            s.addListening(t, day, 5_000, countPlay = heard == Stats.PLAY_AFTER_MS)
        }
    }

    @Test fun countsPlaysAfter30sAndRanks() {
        val s = Stats()
        listen(s, a, today, 200); listen(s, a, today, 60); listen(s, b, today, 40)
        listen(s, c, today, 20) // меньше 30 с — не засчитано
        val w = s.summary(StatsPeriod.WEEK, today)
        assertEquals(3, w.plays)
        assertEquals(2, w.uniqueTracks)
        assertEquals(listOf("Song A", "Song B"), w.topTracks.map { it.track.title })
        assertEquals(2, w.topTracks[0].plays)
        assertEquals("Artist X", w.topArtists.first().name)
        assertEquals(320_000L, w.totalMs)
        assertEquals(7, w.chart.size)
    }

    @Test fun periodsAndStreak() {
        val s = Stats()
        listen(s, a, today - 40, 60)
        listen(s, b, today - 1, 60)
        listen(s, b, today, 60)
        assertEquals(2, s.summary(StatsPeriod.WEEK, today).plays)
        assertEquals(3, s.summary(StatsPeriod.YEAR, today).plays)
        assertEquals(2, s.summary(StatsPeriod.WEEK, today).streak)
        assertEquals(12, s.summary(StatsPeriod.YEAR, today).chart.size)
    }

    @Test fun trimsOldDaysAndRejectsBadTracks() {
        val s = Stats()
        listen(s, a, today - Stats.KEEP_DAYS - 5, 60)
        listen(s, b, today, 60)
        assertTrue(s.data.value.days.keys.all { it > today - Stats.KEEP_DAYS })
        assertTrue("yt:AAAAAAAAAAA" !in s.data.value.tracks)
        s.addListening(SavedTrack("bad", "x"), today, 5_000, true)
        assertEquals(1, s.summary(StatsPeriod.ALL, today).uniqueTracks)
    }
}
