package io.github.glugchik.listentogether.player

import io.github.glugchik.listentogether.ui.formatLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    @Test fun fadeStaysFullBeforeLastSeconds() {
        assertEquals(1f, SleepFade.volume(60_000), 0f)
        assertEquals(1f, SleepFade.volume(SleepFade.FADE_MS), 0f)
    }

    @Test fun fadeGoesDownToSilence() {
        val half = SleepFade.volume(SleepFade.FADE_MS / 2)
        assertTrue(half > 0f && half < 0.5f)
        assertTrue(SleepFade.volume(1_000) < half)
        assertEquals(0f, SleepFade.volume(0), 0f)
        assertEquals(0f, SleepFade.volume(-50), 0f)
    }

    @Test fun leftTimeText() {
        assertEquals("30 мин", formatLeft(30 * 60_000L))
        assertEquals("23 мин", formatLeft(22 * 60_000L + 10_000))
        assertEquals("45 с", formatLeft(45_000))
        assertEquals("1 ч 0 мин", formatLeft(60 * 60_000L))
    }
}
