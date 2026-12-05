package io.github.glugchik.listentogether.player

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import android.net.Uri
import io.github.glugchik.listentogether.sources.Artwork
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.room.ClockSync
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.sources.NewPipeDownloader
import io.github.glugchik.listentogether.sources.TrackSource
import io.github.glugchik.listentogether.sources.TrackUnavailableException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import kotlin.math.abs

/**
 * Плеер, который держит себя в такт с комнатой.
 *
 * Каждые 250 мс сравнивает, где он играет, с тем, где должен играть по общим часам,
 * и подправляет: перемотка при большом расхождении, лёгкое изменение скорости — при малом.
 */
class SyncPlayer(
    context: Context,
    private val scope: CoroutineScope, // главный поток: ExoPlayer работает только в нём
    private val room: StateFlow<RoomState?>,
    private val clock: ClockSync,
    private val localClock: () -> Long,
    /** Текущее «общее» время: в комнате — часы сервера (null, пока не сверены), одному — часы телефона. */
    private val sharedNow: () -> Long?,
    /** true — мы в комнате и надо держать общий такт; false — слушаем одни, плеер сам себе главный. */
    private val strictSync: () -> Boolean,
    private val source: TrackSource,
    http: OkHttpClient,
    private val onTrackEnded: (itemId: String) -> Unit,
) {
    /** Трек не загрузился у этого участника. */
    data class LoadError(val itemId: String, val message: String)

    data class Stats(
        val driftMs: Long? = null,
        val speed: Float = 1f,
        val clockOffsetMs: Long? = null,
        val rttMs: Long? = null,
        val seeks: Int = 0,
        val positionMs: Long = 0,
    )

    /** Громкость звучащей музыки — для волн на экране. */
    val audioLevels = AudioLevels()

    private val player: ExoPlayer = ExoPlayer.Builder(
        context,
        // Свой выход звука: как обычный, только по пути считает громкость (без микрофона и разрешений).
        object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(audioLevels)))
                    .build()
        },
    )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                // Встроенные файлы (метроном) и интернет-потоки через OkHttp.
                DefaultDataSource.Factory(
                    context,
                    OkHttpDataSource.Factory(http).setUserAgent(NewPipeDownloader.USER_AGENT),
                ),
            ),
        )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            /* handleAudioFocus = */ true,
        )
        .build()

    /** Куда выводить звук (null — как решит Android). */
    fun setOutputDevice(device: android.media.AudioDeviceInfo?) = player.setPreferredAudioDevice(device)

    /** Сам плеер — для уведомления и кнопок на экране блокировки (через RoomControlledPlayer). */
    val exoPlayer: Player get() = player

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private val _loadError = MutableStateFlow<LoadError?>(null)
    val loadError: StateFlow<LoadError?> = _loadError.asStateFlow()

    /** Загружается ли сейчас трек (для индикатора). */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val itemId = loadedItemId ?: return
                _loadError.value = LoadError(itemId, "Не удалось воспроизвести трек")
                // YouTube иногда отвечает 403 на ссылку звука посреди песни — новая ссылка обычно помогает.
                // Повторяем сами один раз на песню; если и это не помогло — человек увидит ошибку и кнопку «Повторить».
                if (isExpiredLink(error) && autoRetried.add(itemId)) retry()
            }
        })
    }

    /** Песни, для которых уже был автоповтор (чтобы не повторять бесконечно). */
    private val autoRetried = java.util.Collections.newSetFromMap(object : java.util.LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 50
    })

    private fun isExpiredLink(error: PlaybackException): Boolean {
        var e: Throwable? = error
        while (e != null) {
            if (e is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return e.responseCode == 403 || e.responseCode == 410
            e = e.cause
        }
        return false
    }

    /** Повторить загрузку текущего трека (например, после ошибки сети). */
    fun retry() {
        val itemId = _loadError.value?.itemId ?: return
        _loadError.value = null
        room.value?.current?.trackId?.let(source::invalidate)
        if (loadedItemId == itemId) loadedItemId = null
    }

    private var loopJob: Job? = null
    private var loadedItemId: String? = null
    private var loadingItemId: String? = null
    private var ignoreUntil = 0L
    private var seeks = 0
    private var endedReportedFor: String? = null
    private val driftFilter = SyncMath.DriftFilter()
    private val seekLead = SyncMath.SeekLead()
    private var lastLocalState: RoomState? = null
    private var lastSeekAt = Long.MIN_VALUE / 2

    fun start() {
        if (loopJob != null) return
        loopJob = scope.launch {
            while (isActive) {
                tick()
                delay(TICK_MS)
            }
        }
    }

    fun release() {
        loopJob?.cancel()
        player.release()
    }

    private fun tick() {
        val state = room.value
        val current = state?.current
        if (state == null || current == null) {
            if (loadedItemId != null) {
                player.stop()
                player.clearMediaItems()
                loadedItemId = null
            }
            _stats.value = Stats(clockOffsetMs = clock.best?.offsetMs, rttMs = clock.best?.rttMs, seeks = seeks)
            return
        }

        if (_loadError.value?.itemId == current.id) return
        if (_loadError.value != null) _loadError.value = null // трек сменился — старая ошибка неактуальна
        if (loadedItemId != current.id) {
            if (loadingItemId != current.id) load(current.id, current.trackId)
            return
        }

        val shared = sharedNow()
        if (shared == null) {
            // Часы ещё не сверены — лучше молчать, чем играть невпопад.
            player.playWhenReady = false
            return
        }
        val sample = clock.best
        val strict = strictSync()

        val now = localClock()
        val expected = SyncMath.expectedPosition(state, shared)

        if (state.isPlaying && !player.playWhenReady) {
            if (strict) {
                seekTo(expected, now, playing = true, learn = false)
            } else if (abs(player.currentPosition - expected) > LOCAL_SEEK_THRESHOLD_MS) {
                seekTo(expected, now, playing = false)
            }
            player.playWhenReady = true
        } else if (!state.isPlaying && player.playWhenReady) {
            player.playWhenReady = false
        }

        val actual = player.currentPosition
        val drift = actual - expected
        _stats.value = Stats(
            driftMs = if (driftFilter.isReady) driftFilter.median() else drift,
            speed = player.playbackParameters.speed,
            clockOffsetMs = sample?.offsetMs,
            rttMs = sample?.rttMs,
            seeks = seeks,
            positionMs = actual,
        )

        if (player.playbackState == Player.STATE_ENDED && state.isPlaying) {
            if (endedReportedFor != current.id) {
                endedReportedFor = current.id
                onTrackEnded(current.id)
            }
            return
        }
        if (!strict) {
            // Слушаем одни: никакой подстройки, звук «как есть». Перематываем, только если
            // пришла новая команда (перемотка, смена трека), а плеер не там.
            setSpeed(1f)
            if (state !== lastLocalState) {
                lastLocalState = state
                if (abs(drift) > LOCAL_SEEK_THRESHOLD_MS) seekTo(expected, now, playing = false)
            }
            return
        }

        // После перемотки плееру нужно время, чтобы снова начать играть ровно.
        if (player.playbackState != Player.STATE_READY || now < ignoreUntil) return

        // Большой скачок (кто-то перемотал, сменил трек) — реагируем сразу.
        if (abs(drift) > SyncMath.JUMP_THRESHOLD_MS) {
            seekTo(expected, now, state.isPlaying)
            return
        }
        // Иначе — по сглаженному расхождению, чтобы не дёргаться из-за шума измерений.
        val smoothed = driftFilter.add(drift)
        if (!driftFilter.isReady) return
        if (state.isPlaying) seekLead.onSettledDrift(smoothed)
        val correcting = abs(player.playbackParameters.speed - 1f) > 0.001f
        when (val c = SyncMath.correction(expected + smoothed, expected, state.isPlaying, correcting)) {
            SyncMath.Correction.None -> Unit
            is SyncMath.Correction.Seek ->
                if (!state.isPlaying || now - lastSeekAt >= SyncMath.MIN_SEEK_INTERVAL_MS) {
                    seekTo(expected, now, state.isPlaying)
                } else {
                    // Недавно уже перематывали — догоняем скоростью, без паузы в звуке.
                    setSpeed(1f + if (smoothed < 0) SyncMath.MAX_SPEED_DELTA else -SyncMath.MAX_SPEED_DELTA)
                }
            is SyncMath.Correction.Speed -> setSpeed(c.speed)
        }
        if (BuildConfig.DEBUG && state.isPlaying) {
            Log.d(TAG, "drift=${drift}ms smoothed=${smoothed}ms lead=${seekLead.leadMs}ms speed=${player.playbackParameters.speed}")
        }
    }

    private fun load(itemId: String, trackId: String) {
        loadingItemId = itemId
        _loading.value = true
        player.stop()
        scope.launch {
            val result = runCatching { source.resolve(trackId) }
            if (loadingItemId != itemId) return@launch
            loadingItemId = null
            _loading.value = false
            val stream = result.getOrElse { e ->
                val msg = (e as? TrackUnavailableException)?.userMessage ?: "Не удалось получить трек"
                if (BuildConfig.DEBUG) Log.w(TAG, "resolve failed", e)
                _loadError.value = LoadError(itemId, msg)
                return@launch
            }
            // Название и обложка — для уведомления, экрана блокировки и Bluetooth-магнитол.
            val track = room.value?.current?.takeIf { it.id == itemId }
            val metadata = MediaMetadata.Builder()
                .setTitle(track?.title)
                .setArtist(track?.artist)
                .setArtworkUri(Artwork.safe(source.artworkUrl(trackId))?.let(Uri::parse))
                .build()
            val item = MediaItem.Builder()
                .setUri(stream.uri)
                .setMediaId(itemId)
                .setMediaMetadata(metadata)
                .apply { stream.mimeType?.let(::setMimeType) }
                .build()
            player.setMediaItem(item)
            player.playWhenReady = false
            player.prepare()
            loadedItemId = itemId
            endedReportedFor = null
            driftFilter.reset()
            setSpeed(1f)
        }
    }

    /** Перемотка; во время игры — с упреждением на время самой перемотки. */
    private fun seekTo(positionMs: Long, now: Long, playing: Boolean, learn: Boolean = true) {
        val target = if (playing) positionMs + seekLead.leadMs else positionMs
        val duration = room.value?.current?.durationMs
        player.seekTo(if (duration != null) target.coerceAtMost(duration) else target)
        if (playing) seekLead.onSeekWhilePlaying(learn)
        lastSeekAt = now
        setSpeed(1f)
        seeks++
        driftFilter.reset()
        ignoreUntil = now + SETTLE_AFTER_SEEK_MS
    }

    private fun setSpeed(speed: Float) {
        if (abs(player.playbackParameters.speed - speed) > 0.002f) {
            player.playbackParameters = PlaybackParameters(speed)
        }
    }

    private companion object {
        const val TAG = "SyncPlayer"
        const val TICK_MS = 250L
        const val SETTLE_AFTER_SEEK_MS = 700L
        const val LOCAL_SEEK_THRESHOLD_MS = 250L
    }
}
