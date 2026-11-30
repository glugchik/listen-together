package io.github.glugchik.listentogether.sources

import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.RawResourceDataSource
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.TrackInput

/** Что дать плееру: адрес потока и, если известно, его тип (например, HLS). */
data class PlayableStream(val uri: Uri, val mimeType: String? = null)

/** Превращает trackId (`yt:…` / `sc:…`) в то, что может проиграть плеер. */
interface TrackSource {
    suspend fun resolve(trackId: String): PlayableStream

    /** Забыть сохранённую ссылку (она могла устареть). */
    fun invalidate(trackId: String) {}

    /** Адрес обложки (для уведомления и экрана блокировки), если известен. */
    fun artworkUrl(trackId: String): String? = null
}

/** Ошибка получения трека, с понятным пользователю текстом. */
class TrackUnavailableException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause)

/**
 * Встроенный тестовый метроном (для проверки синхронизации без интернета).
 */
object TestTrack {
    /** Обычный trackId в разрешённом формате, чтобы сервер его принял. */
    const val TRACK_ID = "yt:TESTTRACK00"

    val input = TrackInput(
        trackId = TRACK_ID,
        title = "Тестовый метроном",
        artist = "Listen Together",
        durationMs = 180_000,
    )

    val stream = PlayableStream(RawResourceDataSource.buildRawResourceUri(R.raw.test_metronome), MimeTypes.AUDIO_MP4)
}
