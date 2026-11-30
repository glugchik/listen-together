package io.github.glugchik.listentogether.player

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.room.ClockSync
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.sources.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private val source: TrackSource,
    private val onTrackEnded: (itemId: String) -> Unit,
) {
    data class Stats(
        val driftMs: Long? = null,
        val speed: Float = 1f,
        val clockOffsetMs: Long? = null,
        val rttMs: Long? = null,
        val seeks: Int = 0,
        val positionMs: Long = 0,
    )

    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            /* handleAudioFocus = */ true,
        )
        .build()

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    private var loopJob: Job? = null
    private var loadedItemId: String? = null
    private var loadingItemId: String? = null
    private var ignoreUntil = 0L
    private var seeks = 0
    private var endedReportedFor: String? = null
    private val driftFilter = SyncMath.DriftFilter()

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

        if (loadedItemId != current.id) {
            if (loadingItemId != current.id) load(current.id, current.trackId)
            return
        }

        val sample = clock.best
        if (sample == null) {
            // Часы ещё не сверены — лучше молчать, чем играть невпопад.
            player.playWhenReady = false
            return
        }

        val now = localClock()
        val expected = SyncMath.expectedPosition(state, clock.serverNow(now))

        if (state.isPlaying && !player.playWhenReady) {
            seekTo(expected, now)
            player.playWhenReady = true
        } else if (!state.isPlaying && player.playWhenReady) {
            player.playWhenReady = false
        }

        val actual = player.currentPosition
        val drift = actual - expected
        _stats.value = Stats(
            driftMs = if (driftFilter.isReady) driftFilter.median() else drift,
            speed = player.playbackParameters.speed,
            clockOffsetMs = sample.offsetMs,
            rttMs = sample.rttMs,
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
        // После перемотки плееру нужно время, чтобы снова начать играть ровно.
        if (player.playbackState != Player.STATE_READY || now < ignoreUntil) return

        // Большой скачок (кто-то перемотал, сменил трек) — реагируем сразу.
        if (abs(drift) > SyncMath.JUMP_THRESHOLD_MS) {
            seekTo(expected, now)
            return
        }
        // Иначе — по сглаженному расхождению, чтобы не дёргаться из-за шума измерений.
        val smoothed = driftFilter.add(drift)
        if (!driftFilter.isReady) return
        when (val c = SyncMath.correction(expected + smoothed, expected, state.isPlaying)) {
            SyncMath.Correction.None -> Unit
            is SyncMath.Correction.Seek -> seekTo(c.positionMs, now)
            is SyncMath.Correction.Speed -> setSpeed(c.speed)
        }
        if (BuildConfig.DEBUG && state.isPlaying) {
            Log.d(TAG, "drift=${drift}ms smoothed=${smoothed}ms speed=${player.playbackParameters.speed}")
        }
    }

    private fun load(itemId: String, trackId: String) {
        loadingItemId = itemId
        scope.launch {
            val uri = runCatching { source.resolve(trackId) }.getOrNull()
            if (loadingItemId != itemId) return@launch
            loadingItemId = null
            if (uri == null) return@launch
            player.setMediaItem(MediaItem.fromUri(uri))
            player.playWhenReady = false
            player.prepare()
            loadedItemId = itemId
            endedReportedFor = null
            driftFilter.reset()
            setSpeed(1f)
        }
    }

    private fun seekTo(positionMs: Long, now: Long) {
        player.seekTo(positionMs)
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
    }
}
