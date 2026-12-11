package io.github.glugchik.listentogether.player

/**
 * Таймер сна: через сколько выключить музыку.
 * [endAtElapsed] — момент по SystemClock.elapsedRealtime (не сбивается при смене часов), либо [endOfTrack] — после этой песни.
 */
data class SleepTimer(
    val endAtElapsed: Long? = null,
    val endOfTrack: Boolean = false,
    /** Песня, после которой выключить (для [endOfTrack]). */
    val trackItemId: String? = null,
)

object SleepFade {
    /** Последние столько миллисекунд музыка плавно затихает. */
    const val FADE_MS = 12_000L

    /** Громкость (0..1) при [remainingMs] до конца: до затухания — 1, потом плавно к 0 (по квадрату — на слух ровнее). */
    fun volume(remainingMs: Long): Float {
        if (remainingMs >= FADE_MS) return 1f
        if (remainingMs <= 0) return 0f
        val x = remainingMs.toFloat() / FADE_MS
        return x * x
    }
}
