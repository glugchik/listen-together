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
import io.github.glugchik.listentogether.library.Library
import io.github.glugchik.listentogether.library.LibraryFile
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.player.LocalPlayback
import io.github.glugchik.listentogether.player.PlaybackService
import io.github.glugchik.listentogether.player.RepeatMode
import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.room.TrackInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import io.github.glugchik.listentogether.player.SyncMath
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.EncryptedHostTokenStore
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.sources.Artwork
import io.github.glugchik.listentogether.sources.MusicSource
import io.github.glugchik.listentogether.sources.StreamSelector
import io.github.glugchik.listentogether.ui.theme.ArtworkColors
import io.github.glugchik.listentogether.ui.theme.toArtworkColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import io.github.glugchik.listentogether.sources.SearchResult
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Приложение держит один общий AppSession на всё время работы. */
class ListenTogetherApp : Application() {
    val session: AppSession by lazy { AppSession(this) }

    override fun onCreate() {
        super.onCreate()
        session.widgets.start() // виджет на рабочем столе следит за тем, что играет
    }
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

    private val _quality = MutableStateFlow(
        runCatching { StreamSelector.Quality.valueOf(prefs.getString("quality", null) ?: "") }.getOrDefault(StreamSelector.Quality.HIGH),
    )
    /** Качество звука, выбранное для прослушивания одному. */
    val quality = _quality.asStateFlow()

    fun setQuality(q: StreamSelector.Quality) {
        _quality.value = q
        prefs.edit().putString("quality", q.name).apply()
    }

    /** В комнате у всех одно правило (высокое качество) — иначе телефоны разойдутся по такту. */
    /** Тексты песен (LRCLIB). */
    val lyrics = io.github.glugchik.listentogether.sources.LyricsClient(http)

    val music = MusicSource(http) { if (client.room.value != null) StreamSelector.Quality.HIGH else _quality.value }

    val client = RoomClient(
        hostTokens = EncryptedHostTokenStore(app),
        allowInsecure = BuildConfig.ALLOW_INSECURE_WS,
        localClock = localClock,
    )

    /** Прослушивание «для себя» — без комнаты и сервера. */
    val local = LocalPlayback(localClock)

    /** Любимые, история, плейлисты — хранятся только на этом телефоне. */
    private val libraryFile = LibraryFile(app.filesDir, scope)
    val library = Library(libraryFile.load(), libraryFile::save)
    private val statsFile = io.github.glugchik.listentogether.library.StatsFile(app.filesDir, scope)
    /** Статистика прослушиваний — только на телефоне. */
    val stats = io.github.glugchik.listentogether.library.Stats(statsFile.load(), statsFile::save)

    /** Обложка трека: YouTube — по id, SoundCloud — из недавней загрузки или из библиотеки. */
    fun artworkFor(trackId: String): String? = music.artworkUrl(trackId) ?: library.artworkFor(trackId)

    /** Волна в плеере: включена ли и какой вид (имя из WaveStyle). Только внешний вид, на звук не влияет. */
    private val _waveEnabled = MutableStateFlow(prefs.getBoolean("wave_enabled", true))
    val waveEnabled = _waveEnabled.asStateFlow()
    private val _waveStyle = MutableStateFlow(prefs.getString("wave_style", null) ?: "ZIGZAG")
    val waveStyle = _waveStyle.asStateFlow()

    fun setWaveEnabled(on: Boolean) {
        _waveEnabled.value = on
        prefs.edit().putBoolean("wave_enabled", on).apply()
    }

    fun setWaveStyle(name: String) {
        _waveStyle.value = name.take(32)
        prefs.edit().putString("wave_style", name.take(32)).apply()
    }

    // ---------- Новая версия на GitHub (только сообщаем, ничего не скачиваем) ----------

    private val updates = io.github.glugchik.listentogether.sources.UpdateChecker(http)
    private val _update = MutableStateFlow(savedUpdate())
    val update = _update.asStateFlow()

    /** Найденная раньше версия (чтобы баннер не пропадал после перезапуска), если она ещё не установлена и не скрыта. */
    private fun savedUpdate(): io.github.glugchik.listentogether.sources.UpdateInfo? {
        val v = prefs.getString("update_version", null) ?: return null
        val url = prefs.getString("update_url", null) ?: return null
        if (v == prefs.getString("update_dismissed", null)) return null
        if (!io.github.glugchik.listentogether.sources.UpdateChecker.isNewer(v, BuildConfig.VERSION_NAME)) return null
        if (!url.startsWith(io.github.glugchik.listentogether.sources.UpdateChecker.RELEASES_PAGE_PREFIX)) return null
        return io.github.glugchik.listentogether.sources.UpdateInfo(v, url)
    }

    /** Не чаще раза в ~20 часов. В тестовой сборке не проверяем: у неё своя версия, обновляется она не через релизы. */
    fun checkForUpdates() {
        if (BuildConfig.DEBUG) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("update_checked_at", 0) < UPDATE_INTERVAL_MS) return
        scope.launch {
            val found = updates.check(BuildConfig.VERSION_NAME)
            prefs.edit().putLong("update_checked_at", now).apply()
            if (found != null) {
                prefs.edit().putString("update_version", found.version).putString("update_url", found.pageUrl).apply()
                if (found.version != prefs.getString("update_dismissed", null)) _update.value = found
            }
        }
    }

    /** Кнопка «Проверить обновления» в настройках: сразу, без ожидания суток. Возвращает новую версию или null. */
    suspend fun checkForUpdatesNow(): io.github.glugchik.listentogether.sources.UpdateInfo? {
        val found = updates.check(BuildConfig.VERSION_NAME)
        prefs.edit().putLong("update_checked_at", System.currentTimeMillis()).apply()
        if (found != null) {
            prefs.edit().putString("update_version", found.version).putString("update_url", found.pageUrl).remove("update_dismissed").apply()
            _update.value = found
        }
        return found
    }

    /** «Позже»: эту версию больше не предлагаем (следующую — предложим). */
    fun dismissUpdate() {
        _update.value?.let { prefs.edit().putString("update_dismissed", it.version).apply() }
        _update.value = null
    }

    /** Автопродолжение: когда своя очередь кончилась, включать похожие треки (как в стримингах). */
    private val _autoplay = MutableStateFlow(prefs.getBoolean("autoplay", true))
    val autoplay = _autoplay.asStateFlow()

    fun setAutoplay(on: Boolean) {
        _autoplay.value = on
        prefs.edit().putBoolean("autoplay", on).apply()
        if (on) maybeAutoplay()
    }

    /** Для какой песни уже искали похожие (чтобы не искать дважды). */
    private var autoplayFor: String? = null

    /**
     * «Режим исполнителя»: включили песню со страницы артиста — когда его список кончится,
     * снова играют только его песни (вперемешку), пока не включите что-то другое.
     */
    private data class ArtistLoop(val contextId: Long, val name: String, val tracks: List<SearchResult>)
    private var artistLoop: ArtistLoop? = null

    /** Запомнить, что текущий список — песни исполнителя [name]. */
    fun keepPlayingArtist(contextId: Long, name: String, tracks: List<SearchResult>) {
        artistLoop = ArtistLoop(contextId, name, tracks.take(MAX_ARTIST_LOOP))
    }

    /** Список ещё дополняется (остальные песни готовятся) — похожие пока не подставлять. */
    @Volatile private var fillingContext: Long? = null

    fun startFilling(contextId: Long) { fillingContext = contextId }

    fun doneFilling(contextId: Long) {
        if (fillingContext == contextId) fillingContext = null
        maybeAutoplay()
    }

    private fun maybeAutoplay() {
        if (inRoom || !local.needsMore || local.extras.value.repeat != RepeatMode.OFF) return
        if (fillingContext == local.contextId) return
        val cur = local.state.value?.current ?: return
        val loop = artistLoop?.takeIf { it.contextId == local.contextId }
        if (loop == null && !_autoplay.value) return
        if (autoplayFor == cur.id) return
        autoplayFor = cur.id
        if (loop != null) {
            scope.launch { continueArtist(loop, cur) }
            return
        }
        scope.launch {
            val recent = library.data.value.history.take(30).map { it.trackId }.toSet() + cur.trackId
            val related = runCatching { music.related(cur.trackId) }.getOrDefault(emptyList())
            // У SoundCloud для каждого трека нужен отдельный запрос — делаем их параллельно.
            val tracks = related.take(AUTOPLAY_COUNT + 6)
                .map { r -> async { runCatching { music.toTrackInput(r) }.getOrNull() } }
                .awaitAll()
                .filterNotNull()
                .filter { it.trackId !in recent }
                .distinctBy { it.trackId }
                .take(AUTOPLAY_COUNT)
            // список ещё дополняется — похожие не подставляем (попробуем снова, когда он готов)
            if (fillingContext == local.contextId) { autoplayFor = null; return@launch }
            // пока искали, могли включить другую песню или добавить что-то в очередь
            if (local.state.value?.current?.id == cur.id) local.continueWith("Похожие на: ${cur.title.take(40)}", tracks)
        }
    }

    /** Ещё круг песен того же исполнителя (без текущей), вперемешку. */
    private suspend fun continueArtist(loop: ArtistLoop, cur: io.github.glugchik.listentogether.room.QueueItem) {
        val tracks = coroutineScope {
            loop.tracks.shuffled().take(ARTIST_ROUND)
                .map { r -> async { runCatching { music.toTrackInput(r) }.getOrNull() } }
                .awaitAll()
        }.filterNotNull().filter { it.trackId != cur.trackId }.distinctBy { it.trackId }
        if (local.state.value?.current?.id != cur.id) return // пока готовили, включили другое
        local.continueWith(loop.name, tracks)
        // новый круг — тот же исполнитель
        artistLoop = loop.copy(contextId = local.contextId)
    }

    /** Где играет музыка: телефон, наушники, колонка. */
    val outputs by lazy { io.github.glugchik.listentogether.player.AudioOutputs(app) { player.setOutputDevice(it) } }

    /**
     * Выдернули наушники / отключилась колонка — одному ставим паузу, чтобы музыка не заиграла из динамика.
     * В комнате не трогаем: пауза остановила бы музыку у всех.
     */
    private val noisyReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: android.content.Intent) {
            if (intent.action == android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY && !inRoom && local.state.value?.isPlaying == true) pause()
        }
    }

    /** Импорт плейлистов Spotify и SoundCloud. */
    val importer by lazy { io.github.glugchik.listentogether.sources.PlaylistImporter(http, music) }

    /** Виджет на рабочем столе. */
    val widgets by lazy { io.github.glugchik.listentogether.widget.PlayerWidgetUpdater(app, this) }

    /** Мы сейчас в комнате? */
    val inRoom: Boolean get() = client.room.value != null

    /** Что сейчас играет: комната, если вы в ней, иначе своя очередь. */
    val active: StateFlow<RoomState?> =
        combine(client.room, local.state) { room, mine -> room ?: mine }.stateIn(scope, SharingStarted.Eagerly, null)

    val player = SyncPlayer(
        context = app,
        scope = scope,
        room = active,
        clock = client.clock,
        localClock = localClock,
        sharedNow = {
            if (client.room.value != null) {
                client.clock.best?.let { client.clock.serverNow(localClock()) }
            } else {
                localClock()
            }
        },
        strictSync = { client.room.value != null },
        source = music,
        http = http,
        onTrackEnded = { itemId -> if (inRoom) client.next(itemId) else local.next(itemId, auto = true) },
        onUnplayable = { itemId, message ->
            // Слушаем одни — не останавливаемся на сломанной песне, а идём дальше (в комнате решает хост/все: кнопка «Повторить»).
            if (!inRoom) {
                val title = local.state.value?.current?.takeIf { it.id == itemId }?.title
                _notices.tryEmit(if (title != null) "«${title.take(40)}» не играет ($message) — включаю следующую" else "$message — включаю следующую")
                local.next(itemId, auto = true)
            }
        },
        onNetworkStall = { itemId, positionMs ->
            // Одному: пока нет сети, песня стоит на паузе на том же месте (а не «уезжает» вперёд).
            if (!inRoom && local.state.value?.current?.id == itemId && local.state.value?.isPlaying == true) {
                local.pause(positionMs)
                resumeAfterNetwork = itemId
            }
        },
        onNetworkBack = { itemId ->
            if (!inRoom && resumeAfterNetwork == itemId && local.state.value?.current?.id == itemId) {
                local.play(local.state.value?.positionMs ?: 0)
            }
            resumeAfterNetwork = null
        },
    ).also { it.start() }

    /** Песня, которую поставили на паузу из-за пропавшей сети (продолжим, когда сеть вернётся). */
    private var resumeAfterNetwork: String? = null

    /** Короткие сообщения для экрана (например, «песня не играет — включаю следующую»). */
    private val _notices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notices: kotlinx.coroutines.flow.SharedFlow<String> = _notices

    val imageLoader = ImageLoader(app)

    private val _artworkUrl = MutableStateFlow<String?>(null)
    /** Обложка текущего трека (у SoundCloud появляется после загрузки трека). */
    val artworkUrl = _artworkUrl.asStateFlow()

    private val _artworkColors = MutableStateFlow<ArtworkColors?>(null)
    /** Цвета из обложки для темы приложения. */
    val artworkColors = _artworkColors.asStateFlow()

    /** Нужен ли фоновый сервис: вы в комнате или в своей очереди есть трек. */
    val playbackActive: Flow<Boolean> =
        combine(client.room, local.state) { room, mine -> room != null || mine?.current != null }

    // ---------- Звук: эквалайзер, басы, выравнивание громкости ----------

    private val soundJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _sound = MutableStateFlow(
        runCatching { soundJson.decodeFromString(io.github.glugchik.listentogether.player.SoundSettings.serializer(), prefs.getString("sound", null)!!) }
            .getOrDefault(io.github.glugchik.listentogether.player.SoundSettings()).sanitized(),
    )
    val sound = _sound.asStateFlow()
    private val effects = io.github.glugchik.listentogether.player.AudioEffects()

    fun setSound(s: io.github.glugchik.listentogether.player.SoundSettings) {
        val clean = s.sanitized()
        _sound.value = clean
        prefs.edit().putString("sound", soundJson.encodeToString(io.github.glugchik.listentogether.player.SoundSettings.serializer(), clean)).apply()
        effects.apply(clean)
    }

    init {
        // Системное сообщение «звук пойдёт в динамик» (наушники отключились) — без разрешений.
        androidx.core.content.ContextCompat.registerReceiver(
            app,
            noisyReceiver,
            android.content.IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Запоминаем код комнаты, чтобы быстро вернуться.
        scope.launch {
            client.room.collect { r -> r?.code?.let { prefs.edit().putString("code", it).apply() } }
        }
        // Вошли в комнату: если вы её только что создали, своя музыка переезжает в комнату,
        // иначе своя очередь просто закрывается.
        scope.launch {
            client.room.map { it != null }.distinctUntilChanged().collect { joined ->
                if (joined) {
                    val t = pendingTransfer
                    pendingTransfer = null
                    local.clear()
                    if (t != null) transferToRoom(t)
                }
            }
        }
        // Есть что играть — запускаем фоновый сервис (он сам остановится, когда станет нечего).
        scope.launch {
            playbackActive.distinctUntilChanged().collect { on ->
                if (on) runCatching { app.startService(Intent(app, PlaybackService::class.java)) }
            }
        }
        // Старые записи истории SoundCloud без обложки — один раз дотягиваем (немного, в фоне).
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(3_000)
            library.data.value.history.asSequence()
                .filter { it.artworkUrl == null && it.trackId.startsWith("sc:") }
                .take(12)
                .forEach { t -> music.fetchArtwork(t.trackId)?.let { library.rememberArtwork(t.trackId, it) } }
        }
        // Эквалайзер подключаем к звуку плеера (и заново, если Android поменял «звуковую сессию»).
        scope.launch {
            effects.apply(_sound.value)
            player.audioSession.collect { effects.attach(it) }
        }
        // Статистика: каждые 5 с, пока музыка звучит, добавляем время текущей песне;
        // прослушивание засчитывается один раз, когда песня проиграла 30 с.
        scope.launch {
            var itemId: String? = null
            var heard = 0L
            var counted = false
            while (true) {
                delay(STATS_STEP_MS)
                val item = active.value?.current ?: continue
                if (item.id != itemId) { itemId = item.id; heard = 0; counted = false }
                if (!player.exoPlayer.isPlaying) continue
                heard += STATS_STEP_MS
                val countNow = !counted && heard >= io.github.glugchik.listentogether.library.Stats.PLAY_AFTER_MS
                if (countNow) counted = true
                stats.addListening(
                    SavedTrack.from(item).copy(artworkUrl = artworkFor(item.trackId)),
                    java.time.LocalDate.now().toEpochDay(), STATS_STEP_MS, countNow,
                )
            }
        }
        // Своя очередь кончилась на текущей песне — подбираем похожие.
        scope.launch { local.state.collect { maybeAutoplay() } }
        // Каждый новый трек (и в комнате, и одному) попадает в историю.
        scope.launch {
            active.map { it?.current }.distinctUntilChangedBy { it?.id }.collect { item ->
                // обложку кладём сразу — иначе у SoundCloud она не успевает сохраниться
                if (item != null) library.addToHistory(SavedTrack.from(item).copy(artworkUrl = artworkFor(item.trackId)))
            }
        }
        scope.launch {
            combine(active, player.loading) { room, _ -> room?.current?.trackId?.let { it to artworkFor(it) } }
                .distinctUntilChanged()
                .collect { pair ->
                    val url = pair?.second
                    if (pair != null && url != null) library.rememberArtwork(pair.first, url)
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
    // В комнате команды уходят на сервер (и выполняются у всех), одному — сразу в свою очередь.

    private fun currentPosition(): Long? {
        val state = active.value ?: return null
        return if (inRoom) {
            SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
        } else {
            player.exoPlayer.currentPosition // одному главный — сам плеер
        }
    }

    // ---------- Таймер сна ----------

    private val _sleep = MutableStateFlow<io.github.glugchik.listentogether.player.SleepTimer?>(null)
    /** Включённый таймер сна или null. */
    val sleepTimer: StateFlow<io.github.glugchik.listentogether.player.SleepTimer?> = _sleep
    private var sleepJob: Job? = null

    /** Выключить музыку через [minutes] минут. */
    fun startSleepTimer(minutes: Int) =
        runSleep(io.github.glugchik.listentogether.player.SleepTimer(endAtElapsed = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L))

    /** Выключить после текущей песни. */
    fun sleepAfterThisTrack() {
        val id = active.value?.current?.id ?: return
        runSleep(io.github.glugchik.listentogether.player.SleepTimer(endOfTrack = true, trackItemId = id))
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _sleep.value = null
        player.exoPlayer.volume = 1f
    }

    private fun runSleep(timer: io.github.glugchik.listentogether.player.SleepTimer) {
        sleepJob?.cancel()
        player.exoPlayer.volume = 1f
        _sleep.value = timer
        sleepJob = scope.launch {
            while (true) {
                val p = player.exoPlayer
                val remaining: Long = if (timer.endOfTrack) {
                    // Песня сменилась (закончилась или переключили) — пора.
                    if (active.value?.current?.id != timer.trackItemId) 0L
                    else if (p.duration > 0) p.duration - p.currentPosition else Long.MAX_VALUE
                } else {
                    timer.endAtElapsed!! - android.os.SystemClock.elapsedRealtime()
                }
                if (remaining <= 0) break
                // Затихаем только пока музыка правда играет (на паузе громкость не трогаем).
                if (p.isPlaying) p.volume = io.github.glugchik.listentogether.player.SleepFade.volume(remaining)
                delay(if (remaining < io.github.glugchik.listentogether.player.SleepFade.FADE_MS) 100L else 1000L)
            }
            // Одному — пауза. В комнате пауза остановила бы музыку всем, поэтому выходим из комнаты: тихо станет только у тебя.
            if (inRoom) client.leave() else pause()
            _sleep.value = null
            sleepJob = null
            delay(400) // дать паузе сработать, потом вернуть громкость на следующий раз
            player.exoPlayer.volume = 1f
            _notices.tryEmit("Таймер сна: музыка выключена")
        }
    }

    fun play() { currentPosition()?.let { if (inRoom) client.play(it) else local.play(it) } }
    fun pause() { currentPosition()?.let { if (inRoom) client.pause(it) else local.pause(it) } }

    fun togglePlay() {
        val state = active.value ?: return
        if (state.isPlaying) pause() else play()
    }

    fun seekBy(deltaMs: Long) { currentPosition()?.let { seekTo(it + deltaMs) } }
    fun seekTo(positionMs: Long) = if (inRoom) client.seek(positionMs) else local.seek(positionMs.coerceAtLeast(0))
    fun next() {
        val id = active.value?.current?.id
        if (inRoom) client.next(id) else local.next(id)
    }

    /** «Назад»: одному — в начало песни или предыдущая; в комнате — в начало песни (у всех). */
    fun previous() {
        if (inRoom) client.seek(0) else local.previous(player.exoPlayer.currentPosition)
    }

    /** Смахнули мини-плеер вправо — сразу предыдущая песня (без «сначала в начало»). */
    fun previousTrack() {
        if (inRoom) client.seek(0) else local.previous(0)
    }

    fun toggleShuffle() = local.toggleShuffle()
    fun cycleRepeat() = local.cycleRepeat()

    // ---------- «Слушать вместе» из своей музыки ----------

    /** Что играло одному в момент создания комнаты. */
    private data class Transfer(
        val current: TrackInput,
        val next: List<TrackInput>,
        val positionMs: Long,
        val playing: Boolean,
        val at: Long,
    )

    private var pendingTransfer: Transfer? = null

    private fun QueueItem.toInput() = TrackInput(trackId, title, artist, durationMs)

    /** Перед созданием комнаты запоминаем свою музыку — она продолжит играть уже у всех. */
    fun prepareTransfer() {
        val s = local.state.value
        val cur = s?.current
        pendingTransfer = if (s == null || cur == null) {
            null
        } else {
            Transfer(
                current = cur.toInput(),
                next = s.queue.take(ROOM_BATCH - 1).map { it.toInput() },
                positionMs = player.exoPlayer.currentPosition.coerceAtLeast(0),
                playing = s.isPlaying,
                at = localClock(),
            )
        }
    }

    /** Вход в чужую комнату или отмена — ничего не переносим. */
    fun cancelTransfer() { pendingTransfer = null }

    /** Сколько своих треков переедет в комнату (для подсказки на экране). */
    fun transferableCount(): Int = local.state.value?.let { s -> if (s.current == null) 0 else 1 + minOf(s.queue.size, ROOM_BATCH - 1) } ?: 0

    /**
     * Переносим в комнату: текущий трек (с того же места) и следующие из очереди.
     * Всего не больше [ROOM_BATCH] команд подряд — сервер ограничивает частоту.
     */
    private fun transferToRoom(t: Transfer) {
        client.queueAdd(t.current)
        t.next.forEach(client::queueAdd)
        val pos = (t.positionMs + if (t.playing) localClock() - t.at else 0L).coerceAtLeast(0)
        if (t.playing) client.play(pos) else client.seek(pos)
    }

    // ---------- Очередь ----------

    fun queueAdd(track: TrackInput) = if (inRoom) client.queueAdd(track) else local.add(track)
    /** Одному: убрать всё, что добавили «В очередь» вручную. */
    fun clearManualQueue() { if (!inRoom) local.clearManual() }

    fun queueRemove(itemId: String) = if (inRoom) client.queueRemove(itemId) else local.remove(itemId)
    fun queueMove(itemId: String, toIndex: Int) = if (inRoom) client.queueMove(itemId, toIndex) else local.move(itemId, toIndex)

    /** Сыграть трек из очереди прямо сейчас. */
    fun playNow(itemId: String) {
        if (inRoom) {
            client.queueMove(itemId, 0)
            client.next(client.room.value?.current?.id)
        } else {
            local.playNow(itemId)
        }
    }

    /** Включить одну песню сейчас: одному — сразу, в комнате — в общую очередь. */
    fun playTrack(track: TrackInput) = if (inRoom) client.queueAdd(track) else local.playTrackNow(track)

    /** «Играть следующим»: одному — сразу после текущей; в комнате — в конец общей очереди. */
    fun playNext(track: TrackInput) = if (inRoom) client.queueAdd(track) else local.playNext(track)

    /**
     * Нажали песню в списке. Одному — она играет сразу, дальше идут следующие песни списка.
     * В комнате — песня добавляется в общую очередь (как в совместных сессиях стримингов).
     */
    fun playFrom(tracks: List<TrackInput>, index: Int, name: String?) {
        if (tracks.isEmpty()) return
        if (inRoom) client.queueAdd(tracks[index.coerceIn(0, tracks.lastIndex)]) else local.playFrom(tracks, index, name)
    }

    /**
     * «Слушать» весь список. Одному — с первой песни.
     * В комнате добавляем только первые [ROOM_BATCH], чтобы не упереться в ограничение сервера на частоту команд.
     * @return сколько треков добавлено
     */
    fun playAll(tracks: List<TrackInput>, name: String?): Int {
        if (tracks.isEmpty()) return 0
        return if (inRoom) {
            val batch = tracks.take(ROOM_BATCH)
            batch.forEach(client::queueAdd)
            batch.size
        } else {
            local.playFrom(tracks, 0, name)
            tracks.size
        }
    }

    // ---------- «Общий вкус» в комнате ----------

    /** Мои любимые для комнаты: чаще всего слушаемые за месяц, потом любимые и недавние. До 12. */
    fun myTaste(): List<io.github.glugchik.listentogether.room.TasteTrack> {
        val top = stats.summary(io.github.glugchik.listentogether.library.StatsPeriod.MONTH, java.time.LocalDate.now().toEpochDay()).topTracks.map { it.track }
        val lib = library.data.value
        return io.github.glugchik.listentogether.room.Taste.clean(
            (top + lib.favorites + lib.history).map { io.github.glugchik.listentogether.room.TasteTrack(it.trackId, it.title, it.artist) },
        )
    }

    /** Поделиться своими любимыми с комнатой. false — делиться пока нечем. */
    fun shareMyTaste(): Boolean {
        val mine = myTaste()
        if (mine.isEmpty() || !inRoom) return false
        client.shareTaste(mine)
        return true
    }

    /** Добавить в очередь комнаты подборку из вкусов всех, кто поделился. Возвращает, сколько добавлено. */
    fun addTasteMix(): Int {
        val room = client.room.value ?: return 0
        val exclude = (room.queue.map { it.trackId } + listOfNotNull(room.current?.trackId)).toSet()
        val mix = io.github.glugchik.listentogether.room.Taste.mix(client.tastes.value, exclude, ROOM_BATCH)
        mix.forEach { client.queueAdd(TrackInput(it.trackId, it.title, it.artist)) }
        return mix.size
    }

    /** Закрыть свой плеер (одному): остановить и очистить очередь. */
    fun stopLocal() = local.clear()

    companion object {
        private const val STATS_STEP_MS = 5_000L
        /** Сколько треков разом можно добавить в комнату (сервер разрешает до 20 команд подряд). */
        const val ROOM_BATCH = 15
        /** Сколько похожих треков ставить при автопродолжении. */
        const val AUTOPLAY_COUNT = 10
        private const val UPDATE_INTERVAL_MS = 20L * 60 * 60 * 1000
        private const val MAX_ARTIST_LOOP = 60
        private const val ARTIST_ROUND = 20
    }

    /** Обложка картинкой для постера (без чёрных полос YouTube); null — обложки нет или не загрузилась. */
    suspend fun artworkBitmap(trackId: String, sizePx: Int = 900): Bitmap? {
        val base = artworkFor(trackId) ?: return null
        // У YouTube есть обложка побольше (не у всех видео) — сначала пробуем её.
        val candidates = listOfNotNull(
            base.takeIf { "i.ytimg.com" in it && "hqdefault" in it }?.replace("hqdefault", "maxresdefault"),
            base,
        )
        var url = base
        var result: SuccessResult? = null
        for (u in candidates) {
            val request = ImageRequest.Builder(app).data(u).size(sizePx).allowHardware(false).build()
            result = imageLoader.execute(request) as? SuccessResult
            if (result != null) { url = u; break }
        }
        if (result == null) return null
        return withContext(Dispatchers.Default) {
            val bmp = result.image.toBitmap()
            val scale = Artwork.cropScaleFor(url)
            if (scale <= 1f) bmp else {
                val h = (bmp.height / scale).toInt()
                val w = minOf(bmp.width, h)
                Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
            }
        }
    }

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
