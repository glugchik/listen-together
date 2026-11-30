package io.github.glugchik.listentogether.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.player.SyncMath
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.EncryptedHostTokenStore
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.MusicService
import io.github.glugchik.listentogether.sources.MusicSource
import io.github.glugchik.listentogether.sources.SearchResult
import io.github.glugchik.listentogether.sources.TestTrack
import io.github.glugchik.listentogether.sources.TrackUnavailableException
import android.graphics.Bitmap
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.glugchik.listentogether.sources.Artwork
import io.github.glugchik.listentogether.ui.theme.ArtworkColors
import io.github.glugchik.listentogether.ui.theme.toArtworkColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class RoomViewModel(app: Application) : AndroidViewModel(app) {
    private val localClock: () -> Long = SystemClock::elapsedRealtime
    private val http = OkHttpClient()

    /** Адрес сервера и ник запоминаем между запусками (это не секреты). */
    private val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    val savedServer: String
        get() = if (canEditServer) prefs.getString("server", null) ?: defaultServerUrl else defaultServerUrl
    val savedNick: String get() = prefs.getString("nick", null) ?: ""
    /** Код последней комнаты — чтобы быстро вернуться, если выкинуло или вышли случайно. */
    val savedCode: String get() = prefs.getString("code", null) ?: ""

    private fun remember(serverUrl: String, nick: String) {
        prefs.edit().putString("server", serverUrl.trim()).putString("nick", nick.trim()).apply()
    }
    private val music = MusicSource(http)

    val client = RoomClient(
        hostTokens = EncryptedHostTokenStore(app),
        allowInsecure = BuildConfig.ALLOW_INSECURE_WS,
        localClock = localClock,
    )

    val player = SyncPlayer(
        context = app,
        scope = viewModelScope,
        room = client.room,
        clock = client.clock,
        localClock = localClock,
        source = music,
        http = http,
        onTrackEnded = { itemId -> client.next(itemId) },
    ).also { it.start() }

    /** Сообщение для пользователя (ошибка или событие). */
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    // ---------- Обложка и цвета ----------

    val imageLoader = ImageLoader(app)

    /** Адрес обложки текущего трека (у SoundCloud появляется после загрузки трека). */
    private val _artworkUrl = MutableStateFlow<String?>(null)
    val artworkUrl = _artworkUrl.asStateFlow()

    /** Цвета из обложки для темы приложения. */
    private val _artworkColors = MutableStateFlow<ArtworkColors?>(null)
    val artworkColors = _artworkColors.asStateFlow()

    fun artworkFor(trackId: String): String? = music.artworkUrl(trackId)

    private suspend fun extractColors(url: String): ArtworkColors? {
        val request = ImageRequest.Builder(getApplication<Application>())
            .data(url)
            .size(160)
            .allowHardware(false) // Palette нужен доступ к пикселям
            .build()
        val result = imageLoader.execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            var bmp = result.image.toBitmap()
            if (Artwork.cropScaleFor(url) > 1f) {
                // убираем чёрные полосы YouTube, берём центр
                val h = (bmp.height / Artwork.cropScaleFor(url)).toInt()
                val w = minOf(bmp.width, h)
                bmp = Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
            }
            Palette.from(bmp).generate().toArtworkColors()
        }
    }

    init {
        // Запоминаем код и созданной комнаты тоже.
        viewModelScope.launch {
            client.room.collect { r -> r?.code?.let { prefs.edit().putString("code", it).apply() } }
        }
        viewModelScope.launch {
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
        viewModelScope.launch {
            client.events.collect { e ->
                _message.value = when (e) {
                    is RoomClient.Event.Error -> errorText(e.code)
                    is RoomClient.Event.Kicked -> if (e.banned) "Хост заблокировал вас в этой комнате" else "Хост удалил вас из комнаты"
                    RoomClient.Event.HostRevoked -> "Вы больше не хост этой комнаты"
                }
            }
        }
    }

    fun dismissMessage() { _message.value = null }

    /** Проверяем поля сразу, чтобы не гонять заведомо неверные запросы на сервер. */
    private fun validate(nick: String, password: String, code: String? = null): String? = when {
        !Validation.isValidNick(nick) -> "Ник: от 1 до ${Validation.MAX_NICK_LENGTH} символов"
        password.isNotEmpty() && !Validation.isValidPassword(password) -> "Пароль: от 4 до 64 символов"
        code != null && !Validation.isValidCode(Validation.normalizeCode(code)) -> "Код комнаты — 6 символов"
        else -> null
    }

    fun create(serverUrl: String, nick: String, password: String) {
        validate(nick, password)?.let { _message.value = it; return }
        remember(serverUrl, nick)
        runCatching { client.create(serverUrl, nick, password.ifEmpty { null }) }
            .onFailure { _message.value = it.message }
    }

    fun join(serverUrl: String, code: String, nick: String, password: String) {
        validate(nick, password, code)?.let { _message.value = it; return }
        remember(serverUrl, nick)
        prefs.edit().putString("code", Validation.normalizeCode(code)).apply()
        runCatching { client.join(serverUrl, code, nick, password.ifEmpty { null }) }
            .onFailure { _message.value = it.message }
    }

    fun leave() = client.leave()

    fun cancelConnect() = client.cancel()

    fun addTestTrack() = client.queueAdd(TestTrack.input)

    // ---------- Поиск ----------

    data class SearchUi(
        val service: MusicService = MusicService.YOUTUBE,
        val query: String = "",
        val loading: Boolean = false,
        val results: List<SearchResult> = emptyList(),
        val error: String? = null,
        /** url результата, который сейчас добавляется */
        val adding: String? = null,
    )

    private val _search = MutableStateFlow(SearchUi())
    val search = _search.asStateFlow()
    private var searchJob: Job? = null

    fun setSearchService(service: MusicService) {
        _search.value = _search.value.copy(service = service, results = emptyList(), error = null)
        if (_search.value.query.isNotBlank()) runSearch()
    }

    fun setSearchQuery(q: String) {
        _search.value = _search.value.copy(query = q.take(200))
    }

    fun runSearch() {
        val s = _search.value
        if (s.query.isBlank()) return
        searchJob?.cancel()
        _search.value = s.copy(loading = true, error = null)
        searchJob = viewModelScope.launch {
            val result = runCatching { music.search(s.service, s.query) }
            result.exceptionOrNull()?.let { if (BuildConfig.DEBUG) android.util.Log.w("Search", "search failed", it) }
            _search.value = _search.value.copy(
                loading = false,
                results = result.getOrDefault(emptyList()),
                error = result.exceptionOrNull()?.let { (it as? TrackUnavailableException)?.userMessage ?: "Поиск не удался" }
                    ?: if (result.getOrNull()?.isEmpty() == true) "Ничего не найдено" else null,
            )
        }
    }

    fun addResult(r: SearchResult) {
        if (_search.value.adding != null) return
        _search.value = _search.value.copy(adding = r.url)
        viewModelScope.launch {
            runCatching { music.toTrackInput(r) }
                .onSuccess { client.queueAdd(it) }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось добавить трек" }
            _search.value = _search.value.copy(adding = null)
        }
    }

    fun retryTrack() = player.retry()

    // ---------- Очередь ----------

    fun removeFromQueue(itemId: String) = client.queueRemove(itemId)

    fun moveInQueue(itemId: String, toIndex: Int) = client.queueMove(itemId, toIndex)

    /** Сыграть трек из очереди прямо сейчас: ставим его первым и переключаем. */
    fun playNow(itemId: String) {
        val room = client.room.value ?: return
        client.queueMove(itemId, 0)
        client.next(room.current?.id)
    }

    // ---------- Участники (только хост) ----------

    fun kick(memberId: String) = client.kick(memberId)
    fun ban(memberId: String) = client.ban(memberId)
    fun makeHost(memberId: String) = client.transferHost(memberId)

    fun togglePlay() {
        val state = client.room.value ?: return
        val pos = SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
        if (state.isPlaying) client.pause(pos) else client.play(pos)
    }

    fun seekBy(deltaMs: Long) {
        val state = client.room.value ?: return
        val pos = SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
        client.seek(pos + deltaMs)
    }

    fun seekTo(positionMs: Long) = client.seek(positionMs)

    fun next() = client.next(client.room.value?.current?.id)

    fun isHost(): Boolean = client.hostToken() != null

    fun toggleControlMode() {
        val mode = client.room.value?.controlMode ?: return
        client.setControlMode(if (mode == ControlMode.ALL) ControlMode.HOST else ControlMode.ALL)
    }

    override fun onCleared() {
        player.release()
        client.dispose()
    }

    private fun errorText(code: String) = when (code) {
        "connect_failed" -> "Не удалось подключиться к серверу. Проверьте адрес сервера и интернет"
        "room_not_found" -> "Комната не найдена. Проверьте код"
        "wrong_password" -> "Неверный пароль"
        "banned" -> "Вы заблокированы в этой комнате"
        "room_full" -> "Комната заполнена"
        "rate_limited" -> "Слишком много попыток. Подождите минуту"
        "too_many_rooms", "server_full" -> "Сейчас нельзя создать комнату, попробуйте позже"
        "not_allowed" -> "Хост разрешил управлять только себе"
        "no_track" -> "Сначала добавьте трек"
        "queue_full" -> "Очередь заполнена"
        else -> "Ошибка: $code"
    }

    companion object {
        val defaultServerUrl: String = BuildConfig.DEFAULT_SERVER_URL
        val canEditServer: Boolean = BuildConfig.DEBUG
    }
}
