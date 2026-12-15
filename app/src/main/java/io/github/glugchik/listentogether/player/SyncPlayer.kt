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
import io.github.glugchik.listentogether.sources.TrackMeta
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
    /** Трек так и не заиграл после всех попыток (одному — переходим к следующему). */
    private val onUnplayable: (itemId: String, message: String) -> Unit = { _, _ -> },
    /** Пропал интернет посреди трека: [positionMs] — где остановились (одному — ставим паузу на этом месте). */
    private val onNetworkStall: (itemId: String, positionMs: Long) -> Unit = { _, _ -> },
    /** Интернет вернулся, трек снова загрузился (одному — продолжаем с того же места). */
    private val onNetworkBack: (itemId: String) -> Unit = {},
) {
    /** Трек не загрузился у этого участника. */
    /** [network] — нет связи: такую ошибку плеер повторяет сам, пока сеть не вернётся. */
    data class LoadError(val itemId: String, val message: String, val network: Boolean = false)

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

    /** Номер «звуковой сессии» плеера — к нему подключаются эквалайзер и басы. */
    private val _audioSession = MutableStateFlow(player.audioSessionId)
    val audioSession: StateFlow<Int> = _audioSession.asStateFlow()

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private val _loadError = MutableStateFlow<LoadError?>(null)
    val loadError: StateFlow<LoadError?> = _loadError.asStateFlow()

    /** Загружается ли сейчас трек (для индикатора). */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    init {
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                _audioSession.value = audioSessionId
            }

            override fun onPlayerError(error: PlaybackException) {
                val itemId = loadedItemId ?: return
                val trackId = room.value?.current?.takeIf { it.id == itemId }?.trackId
                if (BuildConfig.DEBUG) Log.w(TAG, "playback error ${error.errorCodeName}", error)
                // Повторяем сами: устаревшая ссылка YouTube (403) — просто берём новую;
                // другая ошибка (звук не читается) — берём новую ссылку и другой формат звука.
                // Позиция не теряется: после загрузки плеер сам встанет на нужное место.
                if (useRetry(itemId)) {
                    if (trackId != null) { if (isExpiredLink(error)) source.invalidate(trackId) else source.markBroken(trackId) }
                    lastHeard = itemId to player.currentPosition // перезагрузка «забудет» место — запоминаем
                    player.stop()
                    loadedItemId = null
                    return
                }
                giveUp(itemId, "Не удалось воспроизвести трек", skippable = error.errorCode !in NETWORK_ERRORS)
            }
        })
    }

    /** Сколько автоповторов уже было у песни (чтобы не повторять бесконечно). */
    private val retries = object : java.util.LinkedHashMap<String, Int>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 50
    }

    private fun useRetry(itemId: String): Boolean {
        val n = retries[itemId] ?: 0
        if (n >= MAX_AUTO_RETRIES) return false
        retries[itemId] = n + 1
        return true
    }

    /** [skippable] = false — нет интернета: пропускать бессмысленно, следующая песня не загрузится так же. */
    private fun giveUp(itemId: String, message: String, skippable: Boolean = true) {
        val network = !skippable
        _loadError.value = LoadError(itemId, message, network)
        if (skippable) { onUnplayable(itemId, message); return }
        // Нет сети: запоминаем место и сами пробуем снова, всё реже (3 с, 6 с, 12 с … до 30 с).
        // Трек играл — место, где остановился звук; не успел начаться — то место, откуда должен был начаться
        // (пока шли повторы, «общее время» ушло вперёд, но песню никто не слышал).
        val pos = if (loadedItemId == itemId) player.currentPosition
            else lastHeard?.takeIf { it.first == itemId }?.second
                ?: room.value?.takeIf { it.current?.id == itemId }?.positionMs ?: 0L
        netRetryAt = localClock() + NET_RETRY_MS[netRetryStep.coerceAtMost(NET_RETRY_MS.lastIndex)]
        netRetryStep++
        if (stalledItemId != itemId) { stalledItemId = itemId; onNetworkStall(itemId, pos.coerceAtLeast(0)) }
    }

    /** Где остановился звук перед автоперезагрузкой трека после ошибки. */
    private var lastHeard: Pair<String, Long>? = null

    /** Трек, на котором пропала сеть (чтобы после возвращения продолжить). */
    private var stalledItemId: String? = null
    private var netRetryAt = 0L
    private var netRetryStep = 0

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
        retries.remove(itemId)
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

        val err = _loadError.value
        if (err?.itemId == current.id) {
            if (!err.network || localClock() < netRetryAt) return
            retry() // нет сети — пробуем снова сами, без кнопки
        }
        if (_loadError.value != null) _loadError.value = null // трек сменился — старая ошибка неактуальна
        if (stalledItemId != null && stalledItemId != current.id) { stalledItemId = null; netRetryStep = 0 }
        if (loadedItemId != current.id) {
            if (loadingItemId != current.id) load(current.id, current.trackId)
            return
        }
        prefetchNext(state)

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
            val track = room.value?.current?.takeIf { it.id == itemId }
            val meta = track?.let { TrackMeta(it.title, it.artist, it.durationMs) }
            val started = android.os.SystemClock.elapsedRealtime()
            val result = runCatching { source.resolve(trackId, meta) }
            if (BuildConfig.DEBUG) Log.d(TAG, "resolve $trackId took ${android.os.SystemClock.elapsedRealtime() - started}ms ok=${result.isSuccess}")
            if (loadingItemId != itemId) return@launch
            val stream = result.getOrElse { e ->
                val ex = e as? TrackUnavailableException
                if (BuildConfig.DEBUG) Log.w(TAG, "resolve failed", e)
                // Сбой сети или сервиса — ещё пара попыток с паузой, индикатор загрузки продолжает крутиться.
                if ((ex == null || ex.transient) && useRetry(itemId)) {
                    delay(RETRY_PAUSE_MS)
                    if (loadingItemId == itemId && room.value?.current?.id == itemId) { loadingItemId = null; load(itemId, trackId) }
                    return@launch
                }
                loadingItemId = null
                _loading.value = false
                giveUp(itemId, ex?.userMessage ?: "Не удалось получить трек", skippable = ex?.cause !is java.io.IOException)
                return@launch
            }
            loadingItemId = null
            _loading.value = false
            // Название и обложка — для уведомления, экрана блокировки и Bluetooth-магнитол.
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
            if (stalledItemId == itemId) { stalledItemId = null; netRetryStep = 0; onNetworkBack(itemId) }
            endedReportedFor = null
            driftFilter.reset()
            setSpeed(1f)
        }
    }

    /** Для какой следующей песни уже приготовили ссылку на звук. */
    private var prefetchedFor: String? = null

    /**
     * За ~30 секунд до конца песни заранее узнаём ссылку на звук следующей: она включится сразу,
     * а если с ней что-то не так (сбой, недоступна) — повторы и подбор замены пройдут, пока играет эта.
     * Это один небольшой запрос, сама песня заранее не скачивается.
     */
    private fun prefetchNext(state: RoomState) {
        val next = state.queue.firstOrNull() ?: return
        if (next.id == prefetchedFor) return
        val dur = player.duration
        if (dur <= 0 || dur - player.currentPosition > PREFETCH_BEFORE_END_MS) return
        prefetchedFor = next.id
        if (BuildConfig.DEBUG) Log.d(TAG, "prefetch ${next.trackId}")
        scope.launch {
            runCatching { source.resolve(next.trackId, TrackMeta(next.title, next.artist, next.durationMs)) }
                .onFailure { if (BuildConfig.DEBUG) Log.w(TAG, "prefetch failed", it) }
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
        /** Сколько раз сами повторяем загрузку песни, прежде чем сдаться. */
        const val MAX_AUTO_RETRIES = 3
        /** Паузы между автоповторами, когда нет сети. */
        val NET_RETRY_MS = longArrayOf(3_000, 6_000, 12_000, 20_000, 30_000)
        const val RETRY_PAUSE_MS = 2500L
        const val PREFETCH_BEFORE_END_MS = 30_000L
        val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
    }
}
