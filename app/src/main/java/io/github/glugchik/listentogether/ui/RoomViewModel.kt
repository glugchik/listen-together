package io.github.glugchik.listentogether.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.session
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.ArtistPage
import io.github.glugchik.listentogether.sources.ArtistRef
import io.github.glugchik.listentogether.sources.MusicService
import io.github.glugchik.listentogether.sources.TrackId
import io.github.glugchik.listentogether.sources.mainArtist
import io.github.glugchik.listentogether.sources.MusicSource
import io.github.glugchik.listentogether.sources.SearchResult
import io.github.glugchik.listentogether.sources.ShareLinks
import io.github.glugchik.listentogether.sources.SharedLink
import io.github.glugchik.listentogether.sources.TestTrack
import io.github.glugchik.listentogether.sources.TrackUnavailableException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll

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
    /** Что играет сейчас: комната или своя очередь. */
    val active = session.active

    /** Адрес сервера и ник запоминаем между запусками (это не секреты). */
    val savedServer: String
        get() = if (canEditServer) prefs.getString("server", null) ?: defaultServerUrl else defaultServerUrl
    val savedNick: String get() = prefs.getString("nick", null) ?: ""
    /** Код последней комнаты — чтобы быстро вернуться, если выкинуло или вышли случайно. */
    val savedCode: String get() = prefs.getString("code", null) ?: ""

    /** Знакомство при первом запуске — только новым (без ника и без отметки «уже видели»). */
    private val _showOnboarding = MutableStateFlow(!prefs.getBoolean("onboarded", false) && savedNick.isBlank())
    val showOnboarding = _showOnboarding.asStateFlow()

    fun finishOnboarding(nick: String) {
        saveNick(nick)
        prefs.edit().putBoolean("onboarded", true).apply()
        _showOnboarding.value = false
    }

    /** Ник для экрана (обновляется сразу, как только его поменяли). */
    private val _nick = MutableStateFlow(savedNick)
    val nick = _nick.asStateFlow()

    /** Запомнить ник (если он правильный) — чтобы больше не спрашивать. */
    fun saveNick(nick: String) {
        if (Validation.isValidNick(nick)) {
            prefs.edit().putString("nick", nick.trim()).apply()
            _nick.value = nick.trim()
        }
    }

    private fun remember(serverUrl: String, nick: String) {
        prefs.edit().putString("server", serverUrl.trim()).putString("nick", nick.trim()).apply()
    }

    /** Сообщение для пользователя (ошибка или событие). */
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun artworkFor(trackId: String): String? = session.artworkFor(trackId)

    /** Обложка картинкой для постера. */
    suspend fun posterArtwork(trackId: String) = session.artworkBitmap(trackId)

    // ---------- Звук ----------

    val sound = session.sound
    fun setSound(s: io.github.glugchik.listentogether.player.SoundSettings) = session.setSound(s)

    // ---------- «Общий вкус» ----------

    val tastes = client.tastes
    val tasteAsks = client.tasteAsks

    /** Попросить всех поделиться и сразу поделиться своими. */
    fun startTaste() {
        if (!session.shareMyTaste()) { _message.value = "Сначала послушайте немного музыки — делиться пока нечем"; return }
        client.askTaste()
        toast("Попросили всех поделиться любимыми")
    }

    fun shareMyTaste() {
        if (session.shareMyTaste()) toast("Вы поделились любимыми песнями") else _message.value = "Сначала послушайте немного музыки — делиться пока нечем"
    }

    fun addTasteMix() {
        val n = session.addTasteMix()
        if (n > 0) toast("В очередь добавлено: $n ${if (n % 10 == 1 && n % 100 != 11) "песня" else if (n % 10 in 2..4 && n % 100 !in 12..14) "песни" else "песен"}")
        else _message.value = "Все песни из подборки уже в очереди"
    }

    // ---------- Статистика ----------

    val statsData = session.stats.data
    fun statsSummary(period: io.github.glugchik.listentogether.library.StatsPeriod) =
        session.stats.summary(period, java.time.LocalDate.now().toEpochDay())
    fun clearStats() = session.stats.clear()

    // ---------- Библиотека ----------

    /** Открытый раздел библиотеки: 0 плейлисты, 1 артисты, 2 любимые, 3 история. */
    private val _librarySection = MutableStateFlow(0)
    val librarySection = _librarySection.asStateFlow()
    fun setLibrarySection(i: Int) { _librarySection.value = i.coerceIn(0, 3) }

    val library = session.library.data

    /** Сердечко: добавить в любимые / убрать. */
    fun toggleFavorite(track: SavedTrack) {
        val now = session.library.toggleFavorite(track.copy(artworkUrl = track.artworkUrl ?: artworkFor(track.trackId)))
        if (now) toast("Добавлено в любимые")
    }

    fun removeFavorite(trackId: String) = session.library.removeFavorite(trackId)
    fun removeFromHistory(trackId: String) = session.library.removeFromHistory(trackId)
    fun clearHistory() = session.library.clearHistory()

    fun createPlaylist(name: String, first: SavedTrack?): Boolean {
        val id = session.library.createPlaylist(name, first)
        if (id == null) _message.value = "Не удалось создать плейлист: пустое имя или слишком много плейлистов"
        else if (first != null) toast("Добавлено в «${name.trim()}»")
        return id != null
    }

    fun addToPlaylist(playlistId: String, track: SavedTrack) {
        val name = library.value.playlists.firstOrNull { it.id == playlistId }?.name ?: return
        if (session.library.addToPlaylist(playlistId, track)) toast("Добавлено в «$name»") else toast("Уже есть в «$name»")
    }

    fun removeFromPlaylist(playlistId: String, trackId: String) = session.library.removeFromPlaylist(playlistId, trackId)
    fun moveInPlaylist(playlistId: String, trackId: String, toIndex: Int) = session.library.moveInPlaylist(playlistId, trackId, toIndex)
    fun renamePlaylist(playlistId: String, name: String) = session.library.renamePlaylist(playlistId, name)
    fun deletePlaylist(playlistId: String) = session.library.deletePlaylist(playlistId)

    /** Откуда играет музыка, перемешивание и повтор (когда слушаете одни). */
    val extras = session.local.extras

    /** Нажали песню в списке: играет она, дальше — следующие песни этого списка. */
    fun playFromList(tracks: List<SavedTrack>, index: Int, name: String?) {
        val wasPlaying = active.value?.current != null
        session.playFrom(tracks.map { it.toInput() }, index, name)
        if (session.inRoom && wasPlaying) toast("Добавлено в очередь комнаты")
    }

    /** «Играть следующим». */
    fun playNextSaved(track: SavedTrack) {
        session.playNext(track.toInput())
        toast(if (session.inRoom) "Добавлено в очередь комнаты" else "Будет следующей")
    }

    /** В очередь (после текущих). */
    fun enqueueSaved(track: SavedTrack) {
        session.queueAdd(track.toInput())
        toast("Добавлено в очередь")
    }

    /** Включить весь список (плейлист, любимые). */
    fun playList(tracks: List<SavedTrack>, name: String?) {
        val added = session.playAll(tracks.map { it.toInput() }, name)
        if (session.inRoom && added < tracks.size) toast("В комнату добавлены первые $added треков")
    }

    // Короткие подсказки внизу экрана (не мешают, как окно с OK).
    private val _toast = MutableStateFlow<String?>(null)
    val toastText = _toast.asStateFlow()
    private var toastJob: Job? = null
    private fun toast(text: String) {
        _toast.value = text
        toastJob?.cancel()
        toastJob = viewModelScope.launch { kotlinx.coroutines.delay(2000); _toast.value = null }
    }

    // ---------- «Поделиться → Unison» ----------

    fun handleShare(text: String?) {
        // Ссылка на песню из Unison (https://<сервер>/t/...) — сразу играем.
        io.github.glugchik.listentogether.sources.SongLinks.findIn(text)?.let { openSongLink(it); return }
        val link = ShareLinks.parse(text)
        // Поделились плейлистом Spotify / SoundCloud — предлагаем импорт.
        if (link == null && io.github.glugchik.listentogether.sources.ImportLinks.parse(text) != null) {
            openImport(text.orEmpty().take(500))
            startImport()
            return
        }
        if (link == null) {
            _message.value = "Это не ссылка на трек YouTube, YouTube Music или SoundCloud"
            return
        }
        // В комнате — в очередь комнаты, иначе — в свою очередь.
        addShared(link)
    }

    /**
     * Открыли ссылку на песню Unison. Название и исполнитель уже в ссылке — песня играет сразу, без лишних запросов.
     * Одному — играет сейчас; в комнате — в общую очередь.
     */
    fun openSongLink(link: io.github.glugchik.listentogether.sources.SongLink) {
        link.artworkUrl?.let { music.rememberArtwork(link.trackId, it) }
        viewModelScope.launch {
            val id = io.github.glugchik.listentogether.sources.TrackId.parse(link.trackId) ?: return@launch
            val input = if (link.title != null) {
                io.github.glugchik.listentogether.room.TrackInput(link.trackId, link.title, link.artist)
            } else {
                // Ссылку собрали вручную без названия: у YouTube узнаём его сами.
                (if (id.service == io.github.glugchik.listentogether.sources.MusicService.YOUTUBE)
                    runCatching { music.toTrackInput(SharedLink.YouTube(id.id)) }.getOrNull() else null)
                    ?: io.github.glugchik.listentogether.room.TrackInput(link.trackId, "Песня", link.artist)
            }
            val wasEmpty = active.value?.current == null
            session.playTrack(input)
            toast(if (session.inRoom && !wasEmpty) "Добавлено в очередь комнаты: ${input.title}" else "Сейчас играет: ${input.title}")
        }
    }

    private fun addShared(link: SharedLink) {
        viewModelScope.launch {
            runCatching { music.toTrackInput(link) }
                .onSuccess {
                    // Одному — сразу играет (как в стримингах); в комнате — в общую очередь.
                    val wasEmpty = active.value?.current == null
                    session.playTrack(it)
                    toast(if (session.inRoom && !wasEmpty) "Добавлено в очередь комнаты: ${it.title}" else "Сейчас играет: ${it.title}")
                }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось добавить трек" }
        }
    }

    init {
        session.checkForUpdates()
        viewModelScope.launch { session.notices.collect { _message.value = it } }
        // Комната создана по кнопке «Мой QR» — сразу показываем её QR.
        viewModelScope.launch {
            client.room.collect { r -> if (r != null && qrAfterJoin) { qrAfterJoin = false; _showQr.value = true } }
        }
        viewModelScope.launch {
            client.events.collect { e ->
                _message.value = when (e) {
                    is RoomClient.Event.Error -> {
                        if (e.code == "connect_failed") session.cancelTransfer()
                        errorText(e.code)
                    }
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
        session.prepareTransfer() // своя музыка продолжит играть в новой комнате
        runCatching { client.create(serverUrl, nick, password.ifEmpty { null }) }
            .onFailure { session.cancelTransfer() }
            .onFailure { _message.value = it.message }
    }

    fun join(serverUrl: String, code: String, nick: String, password: String) {
        validate(nick, password, code)?.let { _message.value = it; return }
        remember(serverUrl, nick)
        prefs.edit().putString("code", Validation.normalizeCode(code)).apply()
        session.cancelTransfer() // в чужой комнате своя очередь не нужна
        runCatching { client.join(serverUrl, code, nick, password.ifEmpty { null }) }
            .onFailure { _message.value = it.message }
    }

    fun leave() = client.leave()

    // ---------- Приглашение по ссылке ----------

    /** Код из ссылки-приглашения: форма «Вместе» подставит его (например, если не хватает ника или пароля). */
    private val _inviteCode = MutableStateFlow<String?>(null)
    val inviteCode = _inviteCode.asStateFlow()

    /** Каждый раз, когда нужно показать вкладку «Вместе» (открыли приглашение). */
    private val _openTogether = MutableStateFlow(0)
    val openTogether = _openTogether.asStateFlow()

    /** Показать сообщение (например, от сканера QR). */
    fun showMessage(text: String) { _message.value = text }

    /** Окно «Мой QR» (кнопка на виджете): если комнаты нет — создаём её с сохранённым ником. */
    private val _showQr = MutableStateFlow(false)
    val showQr = _showQr.asStateFlow()
    private var qrAfterJoin = false

    fun requestMyQr() {
        _openTogether.value++
        if (client.room.value != null) { _showQr.value = true; return }
        val nick = savedNick
        if (!Validation.isValidNick(nick)) {
            _message.value = "Введите ник и создайте комнату — потом покажем её QR"
            return
        }
        qrAfterJoin = true
        create(savedServer, nick, "")
    }

    fun dismissQr() { _showQr.value = false }

    /** Открыли ссылку-приглашение: ник уже знаем — сразу входим, иначе просим ввести ник. */
    fun openInvite(code: String) {
        if (!Validation.isValidCode(code)) return
        _openTogether.value++
        val room = client.room.value
        if (room?.code == code) { toast("Вы уже в этой комнате"); return }
        if (room != null) client.leave()
        _inviteCode.value = code
        prefs.edit().putString("code", code).apply()
        val nick = savedNick
        if (Validation.isValidNick(nick)) {
            join(savedServer, code, nick, "")
        } else {
            _message.value = "Введите ник, чтобы войти в комнату $code"
        }
    }

    fun cancelConnect() {
        session.cancelTransfer()
        client.cancel()
    }

    /** Сколько своих треков переедет в новую комнату. */
    fun transferableCount() = session.transferableCount()

    fun addTestTrack() = session.queueAdd(TestTrack.input)

    // ---------- Поиск ----------

    data class SearchUi(
        /** null — искать везде (YouTube Music и SoundCloud вместе). */
        val service: MusicService? = null,
        val query: String = "",
        val loading: Boolean = false,
        val results: List<SearchResult> = emptyList(),
        val error: String? = null,
        /** url результата, который сейчас добавляется */
        val adding: String? = null,
        /** Исполнители по этому запросу (показываются над песнями). */
        val artists: List<ArtistRef> = emptyList(),
    )

    private val _search = MutableStateFlow(SearchUi())
    val search = _search.asStateFlow()
    private var searchJob: Job? = null

    fun setSearchService(service: MusicService?) {
        _search.value = _search.value.copy(service = service, results = emptyList(), error = null)
        if (_search.value.query.isNotBlank()) runSearch()
    }

    fun setSearchQuery(q: String) {
        _search.value = _search.value.copy(query = q.take(200))
    }

    /** Подборка с главной: подставить запрос и сразу искать. */
    fun quickSearch(query: String) {
        _search.value = _search.value.copy(query = query.take(200))
        runSearch()
    }

    // Недавние поиски: последние запросы, только на этом телефоне.
    private val _recentSearches = MutableStateFlow(RecentSearches.decode(prefs.getString("recent_searches", null)))
    val recentSearches = _recentSearches.asStateFlow()

    private fun saveRecent(list: List<String>) {
        _recentSearches.value = list
        prefs.edit().putString("recent_searches", RecentSearches.encode(list)).apply()
    }

    fun removeRecentSearch(q: String) = saveRecent(_recentSearches.value - q)
    fun clearRecentSearches() = saveRecent(emptyList())

    fun runSearch() {
        val s = _search.value
        if (s.query.isBlank()) return
        saveRecent(RecentSearches.add(_recentSearches.value, s.query))
        searchJob?.cancel()
        _search.value = s.copy(loading = true, error = null)
        searchJob = viewModelScope.launch {
            // Исполнителей ищем параллельно с песнями; если не нашлись — просто не показываем.
            val services = s.service?.let { listOf(it) } ?: MusicService.entries
            val artistJobs = services.associateWith { svc -> async { runCatching { music.searchArtists(svc, s.query, limit = 6) }.getOrDefault(emptyList()) } }
            val songJobs = services.associateWith { svc -> async { runCatching { music.search(svc, s.query) } } }
            val songs = songJobs.mapValues { it.value.await() }
            songs.values.mapNotNull { it.exceptionOrNull() }.forEach { if (BuildConfig.DEBUG) android.util.Log.w("Search", "search failed", it) }
            val artists = artistJobs.mapValues { it.value.await() }
            // Везде: если одно место не ответило — показываем то, что нашлось в другом.
            val result: Result<List<SearchResult>> = if (s.service != null) {
                songs.getValue(s.service)
            } else if (songs.values.all { it.isFailure }) {
                songs.values.first()
            } else {
                Result.success(
                    io.github.glugchik.listentogether.sources.SearchMerge.songs(
                        songs[MusicService.YOUTUBE]?.getOrNull().orEmpty(),
                        songs[MusicService.SOUNDCLOUD]?.getOrNull().orEmpty(),
                    ),
                )
            }
            val foundArtists = if (s.service != null) {
                artists.getValue(s.service)
            } else {
                io.github.glugchik.listentogether.sources.SearchMerge.artists(
                    artists[MusicService.YOUTUBE].orEmpty().take(3),
                    artists[MusicService.SOUNDCLOUD].orEmpty().take(3),
                )
            }
            _search.value = _search.value.copy(
                loading = false,
                results = result.getOrDefault(emptyList()),
                error = result.exceptionOrNull()?.let { (it as? TrackUnavailableException)?.userMessage ?: "Поиск не удался" }
                    ?: if (result.getOrNull()?.isEmpty() == true) "Ничего не найдено" else null,
                artists = foundArtists,
            )
        }
    }

    /**
     * Нажали результат поиска: песня играет сразу, а дальше идут следующие результаты
     * (их id узнаём в фоне — для SoundCloud это отдельный запрос на каждый трек).
     */
    fun playResult(r: SearchResult) {
        val s = _search.value
        val artist = io.github.glugchik.listentogether.sources.mainArtist(r.artist)
        // Нажали песню в поиске — дальше играют песни этого же исполнителя (как со страницы исполнителя).
        if (artist == null || session.inRoom) {
            playFromResults(s.results, r, "Поиск: ${s.query.trim().take(40)}")
        } else {
            playByArtist(r, artist, s.results)
        }
    }

    /** Песня играет сразу, а следом — песни её исполнителя с его страницы (по кругу, пока не включите другое). */
    private fun playByArtist(r: SearchResult, artist: String, results: List<SearchResult>) {
        val s = _search.value
        if (s.adding != null) return
        _search.value = s.copy(adding = r.url)
        viewModelScope.launch {
            val first = runCatching { music.toTrackInput(r) }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось включить трек" }
                .getOrNull()
            _search.value = _search.value.copy(adding = null)
            if (first == null) return@launch
            session.playFrom(listOf(first), 0, artist)
            val ctx = session.local.contextId
            session.startFilling(ctx)
            // Его песни — с настоящей страницы исполнителя (на SoundCloud — аккаунт с галочкой).
            val ref = runCatching { music.findArtist(r.service, artist) }.getOrNull()
            val fromPage = ref?.let { runCatching { music.artistPage(it).tracks }.getOrNull() }.orEmpty()
            val sameSong = io.github.glugchik.listentogether.sources.SearchMerge.key(r)
            val tracks = fromPage.filterNot { it.url == r.url || io.github.glugchik.listentogether.sources.SearchMerge.key(it) == sameSong }
                // страница не нашлась — берём из результатов поиска песни с тем же исполнителем
                .ifEmpty { results.filter { it.url != r.url && io.github.glugchik.listentogether.sources.mainArtist(it.artist).equals(artist, ignoreCase = true) } }
            val name = ref?.name ?: artist
            session.local.renameContext(ctx, name)
            val tail = coroutineScope {
                tracks.take(MAX_SEARCH_CONTEXT).map { async { runCatching { music.toTrackInput(it) }.getOrNull() } }.awaitAll()
            }.filterNotNull()
            session.local.appendToContext(ctx, tail)
            if (tracks.isNotEmpty()) session.keepPlayingArtist(ctx, name, tracks)
            session.doneFilling(ctx)
        }
    }

    /** Нажали трек в списке результатов (поиск, страница исполнителя): он играет, дальше — следующие. */
    fun playFromResults(results: List<SearchResult>, r: SearchResult, contextName: String, artistMode: Boolean = false) {
        val s = _search.value
        if (s.adding != null) return
        _search.value = s.copy(adding = r.url)
        viewModelScope.launch {
            val first = runCatching { music.toTrackInput(r) }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось включить трек" }
                .getOrNull()
            _search.value = _search.value.copy(adding = null)
            if (first == null) return@launch
            val wasPlaying = active.value?.current != null
            session.playFrom(listOf(first), 0, contextName)
            if (session.inRoom) {
                if (wasPlaying) toast("Добавлено в очередь комнаты")
                return@launch
            }
            // Остальные результаты после нажатого — продолжение «списка».
            val ctx = session.local.contextId
            session.startFilling(ctx)
            val after = results.dropWhile { it.url != r.url }.drop(1)
            // У исполнителя — по кругу: после последней песни идут те, что были до нажатой.
            val before = if (artistMode) results.takeWhile { it.url != r.url } else emptyList()
            val rest = (after + before).take(MAX_SEARCH_CONTEXT)
            val tail = coroutineScope {
                rest.map { async { runCatching { music.toTrackInput(it) }.getOrNull() } }.awaitAll()
            }.filterNotNull()
            session.local.appendToContext(ctx, tail)
            if (artistMode) session.keepPlayingArtist(ctx, contextName, results)
            session.doneFilling(ctx)
        }
    }

    /** Песня из поиска → запись для библиотеки (узнаём id трека). */
    fun savedFromResult(r: SearchResult, then: (io.github.glugchik.listentogether.library.SavedTrack) -> Unit) {
        viewModelScope.launch {
            runCatching { music.toTrackInput(r) }
                .onSuccess { then(io.github.glugchik.listentogether.library.SavedTrack.from(it).copy(artworkUrl = r.thumbnailUrl ?: artworkFor(it.trackId))) }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось открыть песню" }
        }
    }

    /** «В любимые» прямо из поиска. */
    fun favoriteResult(r: SearchResult) = savedFromResult(r) { toggleFavorite(it) }

    /** «К исполнителю» из поиска. */
    fun openArtistOfResult(r: SearchResult) = openArtistByName(r.service, r.artist)

    /** «В очередь» / «Играть следующим» из поиска. */
    fun enqueueResult(r: SearchResult, next: Boolean) {
        viewModelScope.launch {
            runCatching { music.toTrackInput(r) }
                .onSuccess {
                    if (next) session.playNext(it) else session.queueAdd(it)
                    toast(if (next && !session.inRoom) "Будет следующей" else "Добавлено в очередь")
                }
                .onFailure { _message.value = (it as? TrackUnavailableException)?.userMessage ?: "Не удалось добавить трек" }
        }
    }

    fun retryTrack() = player.retry()

    // ---------- Текст песни ----------

    data class LyricsUi(
        val trackId: String,
        val loading: Boolean = true,
        val lyrics: io.github.glugchik.listentogether.sources.Lyrics? = null,
        val error: String? = null,
    )

    private val _lyrics = MutableStateFlow<LyricsUi?>(null)
    val lyrics = _lyrics.asStateFlow()
    private var lyricsJob: Job? = null

    /** Загрузить текст (только когда его открыли — LRCLIB не видит всю историю прослушивания). */
    fun loadLyrics(item: io.github.glugchik.listentogether.room.QueueItem, force: Boolean = false) {
        val cur = _lyrics.value
        if (!force && cur != null && cur.trackId == item.trackId && cur.error == null) return
        lyricsJob?.cancel()
        _lyrics.value = LyricsUi(item.trackId)
        lyricsJob = viewModelScope.launch {
            val r = runCatching { session.lyrics.get(item.trackId, item.title, item.artist, item.durationMs) }
            ensureActive()
            _lyrics.value = LyricsUi(
                trackId = item.trackId,
                loading = false,
                lyrics = r.getOrNull(),
                error = r.exceptionOrNull()?.let { "Не удалось загрузить текст. Проверьте интернет" },
            )
        }
    }

    /** Точная позиция плеера — для подсветки строк. */
    fun playerPositionMs(): Long = player.exoPlayer.currentPosition

    // ---------- Автопродолжение и подборка «Похоже на …» ----------

    val quality = session.quality
    fun setQuality(q: io.github.glugchik.listentogether.sources.StreamSelector.Quality) = session.setQuality(q)

    /** Какой звук играет: «Opus · 160 кбит/с». */
    fun qualityLabel(trackId: String): String? = music.qualityLabel(trackId)

    val autoplay = session.autoplay
    fun setAutoplay(on: Boolean) = session.setAutoplay(on)

    // ---------- Где играет музыка ----------
    val outputDevices = session.outputs.devices
    val selectedOutput = session.outputs.selectedId
    fun currentOutput() = session.outputs.current()
    fun selectOutput(id: Int?) = session.outputs.select(id)

    val sleepTimer = session.sleepTimer
    fun startSleepTimer(minutes: Int) = session.startSleepTimer(minutes)
    fun sleepAfterThisTrack() = session.sleepAfterThisTrack()
    fun cancelSleepTimer() = session.cancelSleepTimer()

    // ---------- Импорт из Spotify и SoundCloud ----------

    data class ImportUi(
        val link: String = "",
        val running: Boolean = false,
        val progress: io.github.glugchik.listentogether.sources.ImportProgress? = null,
        val error: String? = null,
        /** Готово: id нового плейлиста и строка для человека. */
        val playlistId: String? = null,
        val result: String? = null,
    )

    private val _import = MutableStateFlow<ImportUi?>(null)
    val importUi = _import.asStateFlow()
    private var importJob: Job? = null

    fun openImport(prefill: String = "") { _import.value = ImportUi(link = prefill) }
    fun setImportLink(text: String) { _import.value = _import.value?.copy(link = text.take(500), error = null) }
    fun closeImport() { importJob?.cancel(); _import.value = null }

    fun startImport() {
        val ui = _import.value ?: return
        val source = io.github.glugchik.listentogether.sources.ImportLinks.parse(ui.link)
        if (source == null) {
            _import.value = ui.copy(error = "Нужна ссылка на плейлист или альбом Spotify, плейлист SoundCloud или лайки SoundCloud")
            return
        }
        _import.value = ui.copy(running = true, error = null, progress = null, result = null, playlistId = null)
        importJob = viewModelScope.launch {
            runCatching {
                session.importer.run(source) { p -> _import.value = _import.value?.copy(progress = p) }
            }.onSuccess { r ->
                val saved = r.tracks.map { io.github.glugchik.listentogether.library.SavedTrack.from(it).copy(artworkUrl = artworkFor(it.trackId)) }
                val id = if (saved.isEmpty()) null else session.library.importPlaylist(r.name, saved)
                _import.value = _import.value?.copy(
                    running = false,
                    playlistId = id,
                    result = when {
                        saved.isEmpty() -> "Ни одной песни не нашлось"
                        id == null -> "Не удалось создать плейлист (их уже слишком много)"
                        else -> "Готово: «${r.name}» — ${saved.size} из ${r.total} ${tracksWord(r.total)}"
                    },
                )
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _import.value = _import.value?.copy(
                    running = false,
                    error = (e as? TrackUnavailableException)?.userMessage ?: "Не удалось импортировать. Проверьте ссылку и интернет",
                )
            }
        }
    }

    // ---------- Новая версия ----------
    val update = session.update
    fun dismissUpdate() = session.dismissUpdate()

    /** «Проверить обновления»: результат — сообщением. */
    fun checkUpdatesNow() {
        viewModelScope.launch {
            val found = runCatching { session.checkForUpdatesNow() }.getOrElse { _message.value = "Не удалось проверить. Нет интернета?"; return@launch }
            toast(if (found != null) "Вышла Unison ${found.version} — смотрите баннер на Главной" else "У вас последняя версия")
        }
    }

    // ---------- Волна в плеере ----------
    val waveEnabled = session.waveEnabled
    fun setWaveEnabled(on: Boolean) = session.setWaveEnabled(on)
    val waveStyle: kotlinx.coroutines.flow.StateFlow<io.github.glugchik.listentogether.ui.components.WaveStyle> =
        session.waveStyle.map { name ->
            io.github.glugchik.listentogether.ui.components.WaveStyle.entries.firstOrNull { it.name == name }
                ?: io.github.glugchik.listentogether.ui.components.WaveStyle.ZIGZAG
        }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, io.github.glugchik.listentogether.ui.components.WaveStyle.ZIGZAG)
    fun setWaveStyle(style: io.github.glugchik.listentogether.ui.components.WaveStyle) = session.setWaveStyle(style.name)

    /** Подборка на главной: похожие на последнюю прослушанную песню. */
    data class Recs(val basedOn: String, val tracks: List<SearchResult>)

    private val _recs = MutableStateFlow<Recs?>(null)
    val recs = _recs.asStateFlow()

    // Запускаем только после того, как _recs создан: подписка срабатывает сразу,
    // и при пустой истории (новая установка) раньше здесь было падение.
    init { watchRecs() }

    private fun watchRecs() {
        viewModelScope.launch {
            session.library.data
                .map { it.history.firstOrNull() }
                .distinctUntilChangedBy { it?.trackId }
                .collectLatest { last ->
                    if (last == null) { _recs.value = null; return@collectLatest }
                    val list = runCatching { music.related(last.trackId) }.getOrDefault(emptyList())
                    _recs.value = if (list.isEmpty()) null else Recs(last.title, list.take(15))
                }
        }
    }

    // ---------- Исполнитель ----------

    data class ArtistUi(
        val ref: ArtistRef,
        val loading: Boolean = true,
        val page: ArtistPage? = null,
        val error: String? = null,
    )

    private val _artist = MutableStateFlow<ArtistUi?>(null)
    /** Открытая страница исполнителя (null — закрыта). */
    val artist = _artist.asStateFlow()
    private var artistJob: Job? = null

    fun openArtist(ref: ArtistRef) {
        artistJob?.cancel()
        _artist.value = ArtistUi(ref)
        artistJob = viewModelScope.launch {
            val page = runCatching { music.artistPage(ref) }
            // Пока грузилось, страницу могли закрыть («Назад») — тогда не открываем её снова.
            ensureActive()
            _artist.value = ArtistUi(
                ref = ref,
                loading = false,
                page = page.getOrNull(),
                error = page.exceptionOrNull()?.let { (it as? TrackUnavailableException)?.userMessage ?: "Не удалось открыть исполнителя" },
            )
        }
    }

    /** «Перейти к исполнителю» по треку: ищем исполнителя по имени на том же сервисе. */
    fun openArtistOf(trackId: String, artistName: String?) {
        val service = TrackId.parse(trackId)?.service ?: return
        openArtistByName(service, artistName)
    }

    /** Открыть исполнителя по имени на сервисе (ищем его страницу). */
    fun openArtistByName(service: MusicService, artistName: String?) {
        val name = mainArtist(artistName) ?: return
        artistJob?.cancel()
        _artist.value = ArtistUi(ArtistRef(service, url = "", name = name))
        artistJob = viewModelScope.launch {
            val ref = runCatching { music.findArtist(service, name) }.getOrNull()
            ensureActive() // страницу закрыли, пока искали
            if (ref == null) {
                _artist.value = ArtistUi(ArtistRef(service, "", name), loading = false, error = "Исполнитель не найден")
            } else {
                openArtist(ref)
            }
        }
    }

    fun closeArtist() {
        artistJob?.cancel()
        _artist.value = null
    }

    fun toggleFollow(ref: ArtistRef) {
        val now = session.library.toggleFollow(ref.copy(avatarUrl = _artist.value?.page?.avatarUrl ?: ref.avatarUrl))
        toast(if (now) "Вы подписались на ${ref.name}" else "Вы отписались")
    }

    /** «Слушать» / «Перемешать» на странице исполнителя. */
    fun playArtist(shuffle: Boolean) {
        val page = _artist.value?.page ?: return
        if (page.tracks.isEmpty()) return
        if (!session.inRoom && session.local.extras.value.shuffle != shuffle) session.toggleShuffle()
        // Перемешать — начинаем со случайной песни, остальные тоже вперемешку.
        val list = if (shuffle) page.tracks.shuffled() else page.tracks
        playFromResults(list, list.first(), page.ref.name, artistMode = true)
    }

    // ---------- Очередь ----------

    fun removeFromQueue(itemId: String) = session.queueRemove(itemId)
    fun clearManualQueue() = session.clearManualQueue()

    fun moveInQueue(itemId: String, toIndex: Int) = session.queueMove(itemId, toIndex)

    /** Сыграть трек из очереди прямо сейчас. */
    fun playNow(itemId: String) = session.playNow(itemId)

    /** Закрыть свой плеер (когда слушаете одни). */
    fun stopLocal() = session.stopLocal()

    // ---------- Участники (только хост) ----------

    fun kick(memberId: String) = client.kick(memberId)
    fun ban(memberId: String) = client.ban(memberId)
    fun makeHost(memberId: String) = client.transferHost(memberId)

    fun togglePlay() = session.togglePlay()
    fun seekBy(deltaMs: Long) = session.seekBy(deltaMs)
    fun seekTo(positionMs: Long) = session.seekTo(positionMs)
    fun next() = session.next()
    fun previous() = session.previous()
    fun previousTrack() = session.previousTrack()
    fun toggleShuffle() = session.toggleShuffle()
    fun cycleRepeat() = session.cycleRepeat()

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
        /** Сколько следующих результатов поиска ставить в продолжение. */
        const val MAX_SEARCH_CONTEXT = 20
    }
}
