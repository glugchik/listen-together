package io.github.glugchik.listentogether.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URI
import java.util.Locale
import kotlin.math.abs

/** Откуда импортируем. */
sealed interface ImportSource {
    /** Плейлист или альбом Spotify (id — 22 символа). */
    data class Spotify(val kind: String, val id: String) : ImportSource
    /** Плейлист SoundCloud или чьи-то лайки (адрес уже проверен). */
    data class SoundCloud(val url: String, val likes: Boolean) : ImportSource
    /** Короткая ссылка (spotify.link, on.soundcloud.com) — её надо раскрыть. */
    data class Short(val url: String) : ImportSource
}

/** Разбор ссылки для импорта: принимаем только адреса Spotify и SoundCloud. */
object ImportLinks {
    private val SPOTIFY_PATH = Regex("^(?:/intl-[a-z]{2}(?:-[a-zA-Z]{2})?)?/(playlist|album)/([A-Za-z0-9]{22})/?$")
    private val SC_SET = Regex("^/([A-Za-z0-9_-]{1,64})/sets/([A-Za-z0-9_-]{1,128})/?$")
    private val SC_LIKES = Regex("^/([A-Za-z0-9_-]{1,64})/likes/?$")
    private val URL_IN_TEXT = Regex("""https://[^\s"'<>]+""")

    fun parse(text: String?): ImportSource? {
        val raw = URL_IN_TEXT.find(text?.take(2000) ?: return null)?.value ?: return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || uri.port != -1) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.rawPath ?: return null
        return when (host) {
            "open.spotify.com" -> SPOTIFY_PATH.find(path)?.let { ImportSource.Spotify(it.groupValues[1], it.groupValues[2]) }
            "soundcloud.com", "www.soundcloud.com", "m.soundcloud.com" -> when {
                SC_SET.matches(path) -> ImportSource.SoundCloud("https://soundcloud.com${path.trimEnd('/')}", likes = false)
                SC_LIKES.matches(path) -> ImportSource.SoundCloud("https://soundcloud.com${path.trimEnd('/').removeSuffix("/likes")}", likes = true)
                else -> null
            }
            "spotify.link", "on.soundcloud.com" ->
                if (Regex("^/[A-Za-z0-9_-]{1,40}/?$").matches(path)) ImportSource.Short("https://$host$path") else null
            else -> null
        }
    }
}

/** Песня из Spotify: что искать на YouTube Music. */
data class ForeignTrack(val title: String, val artist: String?, val durationMs: Long?)

/** Разбор встраиваемой страницы Spotify (open.spotify.com/embed/...): название и песни. Без ключей и входа. */
object SpotifyEmbed {
    private val NEXT_DATA = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(html: String): Pair<String, List<ForeignTrack>>? {
        val data = NEXT_DATA.find(html)?.groupValues?.get(1) ?: return null
        val root = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        val entity = runCatching {
            root["props"]!!.jsonObject["pageProps"]!!.jsonObject["state"]!!.jsonObject["data"]!!.jsonObject["entity"]!!.jsonObject
        }.getOrNull() ?: return null
        val name = entity["name"]?.jsonPrimitive?.contentOrNull?.take(60)?.ifBlank { null } ?: "Spotify"
        val list = (entity["trackList"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.take(200)?.ifEmpty { null } ?: return@mapNotNull null
            val artist = o["subtitle"]?.jsonPrimitive?.contentOrNull?.trim()?.take(200)?.ifEmpty { null }
            val dur = o["duration"]?.jsonPrimitive?.longOrNull?.takeIf { it in 1..24L * 3600 * 1000 }
            ForeignTrack(title, artist, dur)
        }
        return name to list
    }
}

/** Подбор той же песни на YouTube Music: длительность близко, исполнитель и название совпадают. */
object TrackMatcher {
    private fun norm(s: String?) = (s ?: "").lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    fun best(candidates: List<SearchResult>, want: ForeignTrack): SearchResult? {
        val title = norm(LyricsQuery.cleanTitle(want.title, want.artist))
        val artist = norm(mainArtist(want.artist))
        return candidates.take(10).mapNotNull { c ->
            val dur = if (want.durationMs != null && c.durationMs != null) abs(c.durationMs - want.durationMs) else 0L
            if (dur > 10_000) return@mapNotNull null // другая версия (ремикс, концерт) — пропускаем
            val ct = norm(LyricsQuery.cleanTitle(c.title, c.artist))
            val titleOk = ct.contains(title) || title.contains(ct)
            val artistOk = artist.isEmpty() || norm(c.artist).contains(artist) || norm(c.title).contains(artist)
            if (!titleOk) return@mapNotNull null
            c to (dur / 1000 + if (artistOk) 0 else 20)
        }.minByOrNull { it.second }?.first
    }
}

/** Ход импорта для экрана: «нашли N, подобрали M». */
data class ImportProgress(val name: String, val total: Int, val done: Int, val found: Int)

/** Итог: название плейлиста и песни. */
data class ImportResult(val name: String, val tracks: List<io.github.glugchik.listentogether.room.TrackInput>, val total: Int)

/** Импорт плейлистов Spotify и SoundCloud. Запросы — только к Spotify, SoundCloud и YouTube Music. */
class PlaylistImporter(private val http: OkHttpClient, private val music: MusicSource) {
    private val ua = NewPipeDownloader.USER_AGENT

    suspend fun run(source: ImportSource, onProgress: (ImportProgress) -> Unit): ImportResult = when (source) {
        is ImportSource.Short -> run(resolveShort(source.url) ?: throw TrackUnavailableException("Ссылка не открылась"), onProgress)
        is ImportSource.Spotify -> spotify(source, onProgress)
        is ImportSource.SoundCloud -> soundCloud(source, onProgress)
    }

    /** Раскрыть короткую ссылку; принимаем результат только если он снова наш (Spotify/SoundCloud). */
    private suspend fun resolveShort(url: String): ImportSource? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", ua).head().build()
        runCatching { http.newCall(req).execute().use { it.request.url.toString() } }.getOrNull()
            ?.let { ImportLinks.parse(it) }?.takeIf { it !is ImportSource.Short }
    }

    /** Та же песня на YouTube Music; название и исполнителя оставляем исходные. */
    private suspend fun matchOnYoutube(t: ForeignTrack): io.github.glugchik.listentogether.room.TrackInput? {
        val q = listOfNotNull(mainArtist(t.artist), LyricsQuery.cleanTitle(t.title, t.artist)).joinToString(" ")
        val hit = runCatching { TrackMatcher.best(music.search(MusicService.YOUTUBE, q), t) }.getOrNull() ?: return null
        return runCatching { music.toTrackInput(hit) }.getOrNull()
            ?.let { it.copy(title = t.title.take(200), artist = (mainArtist(t.artist) ?: it.artist)?.take(100)) }
    }

    private suspend fun spotify(src: ImportSource.Spotify, onProgress: (ImportProgress) -> Unit): ImportResult {
        val html = withContext(Dispatchers.IO) {
            val req = Request.Builder().url("https://open.spotify.com/embed/${src.kind}/${src.id}").header("User-Agent", ua).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw TrackUnavailableException("Spotify не открыл плейлист (возможно, он закрытый)")
                val body = r.body.source()
                body.request(MAX_PAGE + 1)
                if (body.buffer.size > MAX_PAGE) throw TrackUnavailableException("Слишком большая страница")
                body.buffer.readUtf8()
            }
        }
        val (name, list) = SpotifyEmbed.parse(html) ?: throw TrackUnavailableException("Не удалось прочитать плейлист Spotify")
        if (list.isEmpty()) throw TrackUnavailableException("В плейлисте нет песен")
        val wanted = list.take(MAX_TRACKS)
        var done = 0
        var found = 0
        onProgress(ImportProgress(name, wanted.size, 0, 0))
        val limit = Semaphore(4) // не заваливаем YouTube запросами
        val matched = coroutineScope {
            wanted.map { t ->
                async {
                    limit.withPermit {
                        // название и исполнителя берём из Spotify — так привычнее
                        val input = matchOnYoutube(t)
                        synchronized(this@PlaylistImporter) {
                            done++; if (input != null) found++
                            onProgress(ImportProgress(name, wanted.size, done, found))
                        }
                        input
                    }
                }
            }.awaitAll()
        }
        return ImportResult(name, matched.filterNotNull().distinctBy { it.trackId }, wanted.size)
    }

    private suspend fun soundCloud(src: ImportSource.SoundCloud, onProgress: (ImportProgress) -> Unit): ImportResult = withContext(Dispatchers.IO) {
        val svc = ServiceList.SoundCloud
        val items = ArrayList<StreamInfoItem>()
        val name: String
        if (src.likes) {
            val channel = runCatching { ChannelInfo.getInfo(svc, src.url) }.getOrNull()
                ?: throw TrackUnavailableException("Не удалось открыть профиль SoundCloud")
            name = "Лайки ${channel.name.take(40)}"
            val tab = channel.tabs.firstOrNull { ChannelTabs.LIKES in it.contentFilters }
                ?: throw TrackUnavailableException("Лайки этого профиля скрыты")
            val first = ChannelTabInfo.getInfo(svc, tab)
            items += first.relatedItems.filterIsInstance<StreamInfoItem>()
            var page: Page? = first.nextPage
            while (page != null && items.size < MAX_TRACKS) {
                val more = runCatching { ChannelTabInfo.getMoreItems(svc, tab, page) }.getOrNull() ?: break
                items += more.items.filterIsInstance<StreamInfoItem>()
                page = more.nextPage
            }
        } else {
            val info = runCatching { PlaylistInfo.getInfo(svc, src.url) }.getOrNull()
                ?: throw TrackUnavailableException("Не удалось открыть плейлист SoundCloud (возможно, он закрытый)")
            name = info.name.take(60).ifBlank { "SoundCloud" }
            items += info.relatedItems.filterIsInstance<StreamInfoItem>()
            var page: Page? = info.nextPage
            while (page != null && items.size < MAX_TRACKS) {
                val more = runCatching { PlaylistInfo.getMoreItems(svc, src.url, page) }.getOrNull() ?: break
                items += more.items.filterIsInstance<StreamInfoItem>()
                page = more.nextPage
            }
        }
        val wanted = items.distinctBy { it.url }.take(MAX_TRACKS)
        if (wanted.isEmpty()) throw TrackUnavailableException("Песен не нашлось")
        var done = 0
        var found = 0
        onProgress(ImportProgress(name, wanted.size, 0, 0))
        val limit = Semaphore(4)
        val tracks = coroutineScope {
            wanted.map { item ->
                async {
                    limit.withPermit {
                        val r = SearchResult(
                            MusicService.SOUNDCLOUD, item.url, item.name,
                            item.uploaderName?.takeIf(String::isNotBlank)?.let(::cleanArtistName),
                            item.duration.takeIf { it > 0 }?.times(1000),
                        )
                        // Песню нельзя слушать бесплатно (SoundCloud Go+) или она скрыта — ищем ту же на YouTube Music.
                        val input = runCatching { music.toTrackInput(r) }.getOrNull()
                            ?: matchOnYoutube(ForeignTrack(item.name, r.artist, r.durationMs))
                        synchronized(this@PlaylistImporter) {
                            done++; if (input != null) found++
                            onProgress(ImportProgress(name, wanted.size, done, found))
                        }
                        input
                    }
                }
            }.awaitAll()
        }
        ImportResult(name, tracks.filterNotNull().distinctBy { it.trackId }, wanted.size)
    }

    companion object {
        /** Не больше, чем помещается в плейлист. */
        const val MAX_TRACKS = 500
        private const val MAX_PAGE = 3L * 1024 * 1024
    }
}
