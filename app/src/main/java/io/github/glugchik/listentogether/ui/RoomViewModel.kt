package io.github.glugchik.listentogether.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.session
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.MusicService
import io.github.glugchik.listentogether.sources.MusicSource
import io.github.glugchik.listentogether.sources.SearchResult
import io.github.glugchik.listentogether.sources.ShareLinks
import io.github.glugchik.listentogether.sources.SharedLink
import io.github.glugchik.listentogether.sources.TestTrack
import io.github.glugchik.listentogether.sources.TrackUnavailableException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RoomViewModel(app: Application) : AndroidViewModel(app) {
    /** Комната и плеер живут в общем объекте приложения — экран только показывает их. */
    private val session = app.session
    private val prefs = session.prefs
    private val music = session.music
    val client = session.client
    val player = session.player
    val imageLoader = session.imageLoader
    val artworkUrl = session.artworkUrl
    val artworkColors = session.artworkColors

    /** Адрес сервера и ник запоминаем между запусками (это не секреты). */
    val savedServer: String
        get() = if (canEditServer) prefs.getString("server", null) ?: defaultServerUrl else defaultServerUrl
    val savedNick: String get() = prefs.getString("nick", null) ?: ""
    /** Код последней комнаты — чтобы быстро вернуться, если выкинуло или вышли случайно. */
    val savedCode: String get() = prefs.getString("code", null) ?: ""

    private fun remember(serverUrl: String, nick: String) {
        prefs.edit().putString("server", serverUrl.trim()).putString("nick", nick.trim()).apply()
    }

    /** Сообщение для пользователя (ошибка или событие). */
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun artworkFor(trackId: String): String? = music.artworkUrl(trackId)

    // ---------- «Поделиться → Listen Together» ----------

    /** Ссылка, присланная до входа в комнату: добавим её сразу после входа. */
    private var pendingShare: SharedLink? = null

    fun handleShare(text: String?) {
        val link = ShareLinks.parse(text)
        if (link == null) {
            _message.value = "Это не ссылка на трек YouTube, YouTube Music или SoundCloud"
            return
        }
        if (client.room.value == null) {
            pendingShare = link
            _message.value = "Войдите в комнату — трек добавится в очередь автоматически"
        } else {
            addShared(link)
        }
    }

    private fun addShared(link: SharedLink) {
        viewModelScope.launch {
            runCatching { music.toTrackInput(link) }
                .onSuccess {
                    client.queueAdd(it)
                    _message.value = "Добавлено в очередь: ${it.title}"
                }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось добавить трек" }
        }
    }

    init {
        viewModelScope.launch {
            client.room.collect { r ->
                if (r != null) pendingShare?.let { pendingShare = null; addShared(it) }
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

    fun togglePlay() = session.togglePlay()
    fun seekBy(deltaMs: Long) = session.seekBy(deltaMs)
    fun seekTo(positionMs: Long) = session.seekTo(positionMs)
    fun next() = session.next()

    fun toggleControlMode() {
        val mode = client.room.value?.controlMode ?: return
        client.setControlMode(if (mode == ControlMode.ALL) ControlMode.HOST else ControlMode.ALL)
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
