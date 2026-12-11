package io.github.glugchik.listentogether.sources

import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.RawResourceDataSource
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.TrackInput

/** Что дать плееру: адрес потока и, если известно, его тип (например, HLS). */
data class PlayableStream(val uri: Uri, val mimeType: String? = null)

/** Превращает trackId (`yt:…` / `sc:…`) в то, что может проиграть плеер. */
/** Что известно о песне — чтобы при беде найти её же в другом месте. */
data class TrackMeta(val title: String, val artist: String?, val durationMs: Long?)

interface TrackSource {
    /** [meta] — название и исполнитель: если сам трек не играет, ищем ту же песню в другом месте. */
    suspend fun resolve(trackId: String, meta: TrackMeta? = null): PlayableStream

    /** Звук этого трека не проигрался: в следующий раз выбрать другой формат. */
    fun markBroken(trackId: String) {}

    /** Забыть сохранённую ссылку (она могла устареть). */
    fun invalidate(trackId: String) {}

    /** Адрес обложки (для уведомления и экрана блокировки), если известен. */
    fun artworkUrl(trackId: String): String? = null
}

/** Ошибка получения трека, с понятным пользователю текстом. */
class TrackUnavailableException(
    val userMessage: String,
    cause: Throwable? = null,
    /** Временный сбой (сеть, сервис тормозит) — есть смысл повторить. */
    val transient: Boolean = false,
    /** Сам трек не играет — можно поискать ту же песню в другом месте. */
    val canSubstitute: Boolean = false,
) : Exception(userMessage, cause)

/**
 * Встроенный тестовый метроном (для проверки синхронизации без интернета).
 */
object TestTrack {
    /** Обычный trackId в разрешённом формате, чтобы сервер его принял. */
    const val TRACK_ID = "yt:TESTTRACK00"

    val input = TrackInput(
        trackId = TRACK_ID,
        title = "Тестовый метроном",
        artist = "Unison",
        durationMs = 180_000,
    )

    val stream = PlayableStream(RawResourceDataSource.buildRawResourceUri(R.raw.test_metronome), MimeTypes.AUDIO_MP4)
}
