package io.github.glugchik.listentogether.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioEffectsTest {
    @Test fun interpolatesBetweenPoints() {
        val db = listOf(6f, 4f, 0f, 0f, 1f)
        assertEquals(6f, AudioEffects.interpolate(30f, db), 0.001f)
        assertEquals(6f, AudioEffects.interpolate(60f, db), 0.001f)
        assertEquals(1f, AudioEffects.interpolate(20_000f, db), 0.001f)
        val mid = AudioEffects.interpolate(120f, db)
        assertTrue(mid < 6f && mid > 4f)
    }

    @Test fun sanitizesSettings() {
        val s = SoundSettings(preset = "NOPE", custom = listOf(50f, -50f), bass = 500).sanitized()
        assertEquals(EqPreset.FLAT.name, s.preset)
        assertEquals(listOf(12f, -12f, 0f, 0f, 0f), s.custom)
        assertEquals(100, s.bass)
        assertEquals(EqPreset.BASS.db, SoundSettings(preset = "BASS").bandsDb)
    }
}
