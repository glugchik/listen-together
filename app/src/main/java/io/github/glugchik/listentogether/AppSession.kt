package io.github.glugchik.listentogether

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.glugchik.listentogether.player.PlaybackService
import io.github.glugchik.listentogether.player.SyncMath
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.EncryptedHostTokenStore
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.sources.Artwork
import io.github.glugchik.listentogether.sources.MusicSource
import io.github.glugchik.listentogether.ui.theme.ArtworkColors
import io.github.glugchik.listentogether.ui.theme.toArtworkColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Приложение держит один общий AppSession на всё время работы. */
class ListenTogetherApp : Application() {
    val session: AppSession by lazy { AppSession(this) }
}

val Context.session: AppSession get() = (applicationContext as ListenTogetherApp).session

/**
 * Комната, плеер и всё, что должно жить дольше экрана.
 *
 * Раньше это жило в экране (ViewModel): закрыл приложение кнопкой «Назад» — музыка остановилась.
 * Теперь живёт, пока вы в комнате; фоновый сервис (PlaybackService) не даёт системе остановить звук.
 */
class AppSession(private val app: Application) {
    val localClock: () -> Long = SystemClock::elapsedRealtime
    private val http = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val music = MusicSource(http)

    val client = RoomClient(
        hostTokens = EncryptedHostTokenStore(app),
        allowInsecure = BuildConfig.ALLOW_INSECURE_WS,
        localClock = localClock,
    )

    val player = SyncPlayer(
        context = app,
        scope = scope,
        room = client.room,
        clock = client.clock,
        localClock = localClock,
        source = music,
        http = http,
        onTrackEnded = { itemId -> client.next(itemId) },
    ).also { it.start() }

    val imageLoader = ImageLoader(app)

    private val _artworkUrl = MutableStateFlow<String?>(null)
    /** Обложка текущего трека (у SoundCloud появляется после загрузки трека). */
    val artworkUrl = _artworkUrl.asStateFlow()

    private val _artworkColors = MutableStateFlow<ArtworkColors?>(null)
    /** Цвета из обложки для темы приложения. */
    val artworkColors = _artworkColors.asStateFlow()

    init {
        // Запоминаем код комнаты, чтобы быстро вернуться.
        scope.launch {
            client.room.collect { r -> r?.code?.let { prefs.edit().putString("code", it).apply() } }
        }
        // Вошли в комнату — запускаем фоновый сервис (он сам остановится, когда выйдем).
        scope.launch {
            client.room.map { it != null }.distinctUntilChanged().collect { inRoom ->
                if (inRoom) runCatching { app.startService(Intent(app, PlaybackService::class.java)) }
            }
        }
        scope.launch {
            combine(client.room, player.loading) { room, _ -> room?.current?.trackId?.let(music::artworkUrl) }
                .distinctUntilChanged()
                .collect { url ->
                    _artworkUrl.value = url
                    if (url == null) {
                        if (client.room.value?.current == null) _artworkColors.value = null
                    } else {
                        runCatching { extractColors(url) }.getOrNull()?.let { _artworkColors.value = it }
                    }
                }
        }
    }

    // ---------- Управление плеером (общее для экрана и уведомления) ----------

    private fun currentPosition(): Long? {
        val state = client.room.value ?: return null
        return SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
    }

    fun play() { currentPosition()?.let(client::play) }
    fun pause() { currentPosition()?.let(client::pause) }

    fun togglePlay() {
        val state = client.room.value ?: return
        if (state.isPlaying) pause() else play()
    }

    fun seekBy(deltaMs: Long) { currentPosition()?.let { client.seek(it + deltaMs) } }
    fun seekTo(positionMs: Long) = client.seek(positionMs)
    fun next() = client.next(client.room.value?.current?.id)

    // ---------- Цвета обложки ----------

    private suspend fun extractColors(url: String): ArtworkColors? {
        val request = ImageRequest.Builder(app)
            .data(url)
            .size(160)
            .allowHardware(false) // Palette нужен доступ к пикселям
            .build()
        val result = imageLoader.execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            var bmp = result.image.toBitmap()
            val scale = Artwork.cropScaleFor(url)
            if (scale > 1f) {
                // убираем чёрные полосы YouTube, берём центр
                val h = (bmp.height / scale).toInt()
                val w = minOf(bmp.width, h)
                bmp = Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
            }
            Palette.from(bmp).generate().toArtworkColors()
        }
    }
}
