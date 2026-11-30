package io.github.glugchik.listentogether.sources

import android.net.Uri
import androidx.media3.datasource.RawResourceDataSource
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.TrackInput

/** Превращает trackId (`yt:…` / `sc:…`) в то, что может проиграть плеер. */
fun interface TrackSource {
    suspend fun resolve(trackId: String): Uri
}

/**
 * Шаг 2: вместо YouTube и SoundCloud всегда играет встроенный тестовый метроном.
 * На шаге 3 здесь появится NewPipeExtractor.
 */
object TestTrackSource : TrackSource {
    /** Обычный trackId в разрешённом формате, чтобы сервер его принял. */
    const val TEST_TRACK_ID = "yt:TESTTRACK00"

    val testTrack = TrackInput(
        trackId = TEST_TRACK_ID,
        title = "Тестовый метроном",
        artist = "Listen Together",
        durationMs = 180_000,
    )

    override suspend fun resolve(trackId: String): Uri =
        RawResourceDataSource.buildRawResourceUri(R.raw.test_metronome)
}
