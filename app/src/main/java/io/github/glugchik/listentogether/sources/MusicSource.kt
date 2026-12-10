package io.github.glugchik.listentogether.sources

import android.net.Uri
import androidx.media3.common.MimeTypes
import io.github.glugchik.listentogether.room.TrackInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.soundcloud.linkHandler.SoundcloudSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.Locale

/** Найденный трек. */
data class SearchResult(
    val service: MusicService,
    val url: String,
    val title: String,
    val artist: String?,
    val durationMs: Long?,
    /** Маленькая обложка для списка (только с разрешённых серверов). */
    val thumbnailUrl: String? = null,
)

/** Исполнитель: канал YouTube Music или пользователь SoundCloud. */
@kotlinx.serialization.Serializable
data class ArtistRef(
    val service: MusicService,
    val url: String,
    val name: String,
    val avatarUrl: String? = null,
    /** Синяя галочка SoundCloud / официальный канал: настоящий исполнитель, а не чужой аккаунт с тем же именем. */
    val verified: Boolean = false,
)

/** Аккаунт из поиска исполнителей — с тем, по чему отличаем настоящего артиста от однофамильцев. */
data class ArtistCandidate(val ref: ArtistRef, val followers: Long, val tracks: Long, val verified: Boolean)

/**
 * На SoundCloud по имени артиста находится много чужих аккаунтов (фанаты, перезаливы).
 * Если есть аккаунты с галочкой — показываем только их. Если нет — несколько самых крупных,
 * а мелкие копии («Пошлая Молли», 4 подписчика) скрываем.
 */
object ArtistFilter {
    const val MIN_FOLLOWERS = 1000L

    fun pickReal(candidates: List<ArtistCandidate>, limit: Int): List<ArtistRef> {
        val verified = candidates.filter { it.verified }
        if (verified.isNotEmpty()) return verified.sortedByDescending { it.followers }.take(limit).map { it.ref.copy(verified = true) }
        val byFollowers = candidates.sortedByDescending { it.followers }
        val big = byFollowers.filter { it.followers >= MIN_FOLLOWERS && it.tracks > 0 }
        val top = byFollowers.firstOrNull()
        return when {
            big.isNotEmpty() -> big.take(minOf(limit, 3)).map { it.ref }
            top != null -> listOf(top.ref) // никого крупного нет — показываем самый заметный аккаунт
            else -> emptyList()
        }
    }
}

/** Страница исполнителя. */
data class ArtistPage(
    val ref: ArtistRef,
    val avatarUrl: String?,
    val bannerUrl: String?,
    val subscribers: Long?,
    val tracks: List<SearchResult>,
)

/**
 * Поиск и получение звука с YouTube Music и SoundCloud через NewPipeExtractor.
 * Всё выполняется на телефоне: сервер комнат музыку не видит и не передаёт.
 */
class MusicSource(
    http: OkHttpClient,
    /** Какое качество выбирать сейчас (в комнате — всегда одинаковое для всех). */
    private val quality: () -> StreamSelector.Quality = { StreamSelector.Quality.HIGH },
) : TrackSource {
    init {
        val locale = Locale.getDefault()
        NewPipe.init(NewPipeDownloader(http), Localization.fromLocale(locale), ContentCountry(locale.country.ifEmpty { "US" }))
    }

    private data class Cached(val stream: PlayableStream, val at: Long)

    /** Ссылки YouTube живут несколько часов, поэтому держим их не дольше часа. */
    private val cache = object : LinkedHashMap<String, Cached>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?) = size > 50
    }

    private fun service(s: MusicService): StreamingService = when (s) {
        MusicService.YOUTUBE -> ServiceList.YouTube
        MusicService.SOUNDCLOUD -> ServiceList.SoundCloud
    }

    // ---------- Исполнители ----------

    /** Найти исполнителей по имени (до [limit]). */
    suspend fun searchArtists(service: MusicService, query: String, limit: Int = 5): List<ArtistRef> = withContext(Dispatchers.IO) {
        val q = query.trim().take(200)
        if (q.isEmpty()) return@withContext emptyList()
        val filter = when (service) {
            MusicService.YOUTUBE -> YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
            MusicService.SOUNDCLOUD -> SoundcloudSearchQueryHandlerFactory.USERS
        }
        val svc = service(service)
        val info = wrapErrors { SearchInfo.getInfo(svc, svc.searchQHFactory.fromQuery(q, listOf(filter), "")) }
        val found = info.relatedItems.filterIsInstance<ChannelInfoItem>()
            .filter { isArtistUrl(service, it.url) && it.name.isNotBlank() }
            .take(20)
            .map {
                ArtistCandidate(
                    ref = ArtistRef(service, it.url, cleanArtistName(it.name), pickImage(it.thumbnails, targetPx = 240)),
                    followers = it.subscriberCount.coerceAtLeast(0),
                    tracks = it.streamCount.coerceAtLeast(0),
                    verified = it.isVerified,
                )
            }
        when (service) {
            // YouTube Music и так ищет только официальные страницы исполнителей
            MusicService.YOUTUBE -> found.take(limit).map { it.ref }
            MusicService.SOUNDCLOUD -> ArtistFilter.pickReal(found, limit)
        }
    }

    /** Найти исполнителя по имени из трека (для «Перейти к исполнителю»). */
    suspend fun findArtist(service: MusicService, name: String): ArtistRef? {
        val main = mainArtist(name) ?: return null
        val found = searchArtists(service, main)
        return found.firstOrNull { norm(it.name) == norm(main) } ?: found.firstOrNull()
    }

    /** Страница исполнителя: фото, подписчики, популярные треки. */
    suspend fun artistPage(ref: ArtistRef): ArtistPage = withContext(Dispatchers.IO) {
        require(isArtistUrl(ref.service, ref.url)) { "bad artist url" }
        val svc = service(ref.service)
        val channel = runCatching { ChannelInfo.getInfo(svc, ref.url) }.getOrNull()
        val tracks = when (ref.service) {
            MusicService.SOUNDCLOUD -> soundCloudArtistTracks(svc, channel, ref)
            MusicService.YOUTUBE -> {
                // У YouTube Music популярные песни исполнителя надёжнее всего находятся поиском по его имени.
                val all = search(MusicService.YOUTUBE, ref.name)
                val own = all.filter { r -> r.artist?.let { norm(it).contains(norm(ref.name)) } == true }
                if (own.size >= 3) own else all
            }
        }
        ArtistPage(
            ref = ref,
            avatarUrl = channel?.avatars?.let { pickImage(it, targetPx = 480) } ?: ref.avatarUrl,
            bannerUrl = channel?.banners?.let { pickImage(it, targetPx = 1080) },
            subscribers = channel?.subscriberCount?.takeIf { it > 0 },
            tracks = tracks,
        )
    }

    /**
     * Треки исполнителя на SoundCloud. У больших артистов «Треки» часто пустые — песни лежат в альбомах,
     * а в некоторых странах лейбл их вовсе скрывает. Тогда ищем его песни по имени (как для YouTube).
     */
    private suspend fun soundCloudArtistTracks(svc: StreamingService, channel: ChannelInfo?, ref: ArtistRef): List<SearchResult> {
        fun tab(filter: String) = channel?.tabs?.firstOrNull { filter in it.contentFilters }
        val own = tab(ChannelTabs.TRACKS)
            ?.let { runCatching { ChannelTabInfo.getInfo(svc, it).relatedItems }.getOrNull() }
            .orEmpty().filterIsInstance<StreamInfoItem>()
        if (own.isNotEmpty()) return own.take(50).map { toResult(MusicService.SOUNDCLOUD, it) }

        val albums = tab(ChannelTabs.ALBUMS)
            ?.let { runCatching { ChannelTabInfo.getInfo(svc, it).relatedItems }.getOrNull() }
            .orEmpty().filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
            .filter { it.url.startsWith("https://soundcloud.com/") }
            .take(4)
        val fromAlbums = coroutineScope {
            albums.map { a ->
                async {
                    runCatching { org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(svc, a.url).relatedItems }
                        .getOrNull().orEmpty().filterIsInstance<StreamInfoItem>()
                }
            }.awaitAll().flatten()
        }.distinctBy { it.url }
        if (fromAlbums.isNotEmpty()) return fromAlbums.take(50).map { toResult(MusicService.SOUNDCLOUD, it) }

        val all = search(MusicService.SOUNDCLOUD, ref.name)
        val key = norm(ref.name)
        val named = all.filter { r -> norm(r.title).contains(key) || r.artist?.let { norm(it).contains(key) } == true }
        if (named.isEmpty() && channel == null) throw TrackUnavailableException("Не удалось открыть исполнителя")
        return named.ifEmpty { all }
    }

    private fun toResult(service: MusicService, it: StreamInfoItem) = SearchResult(
        service = service,
        url = it.url,
        title = it.name,
        artist = it.uploaderName?.takeIf(String::isNotBlank)?.let(::cleanArtistName),
        durationMs = it.duration.takeIf { d -> d > 0 }?.times(1000),
        thumbnailUrl = pickImage(it.thumbnails, targetPx = 240),
    )

    suspend fun search(service: MusicService, query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim().take(200)
        if (q.isEmpty()) return@withContext emptyList()
        val filter = when (service) {
            MusicService.YOUTUBE -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
            MusicService.SOUNDCLOUD -> SoundcloudSearchQueryHandlerFactory.TRACKS
        }
        val svc = service(service)
        val info = wrapErrors { SearchInfo.getInfo(svc, svc.searchQHFactory.fromQuery(q, listOf(filter), "")) }
        info.relatedItems.filterIsInstance<StreamInfoItem>().take(30).map { toResult(service, it) }
    }

    /**
     * Готовит трек для отправки в комнату. Для YouTube id берётся прямо из ссылки,
     * для SoundCloud нужен один запрос, чтобы узнать числовой id.
     */
    suspend fun toTrackInput(result: SearchResult): TrackInput = withContext(Dispatchers.IO) {
        val trackId = when (result.service) {
            MusicService.YOUTUBE -> TrackId.youtube(YoutubeStreamLinkHandlerFactory.getInstance().getId(result.url))
            MusicService.SOUNDCLOUD -> {
                val info = wrapErrors { StreamInfo.getInfo(ServiceList.SoundCloud, result.url) }
                TrackId.soundcloud(info.id)
            }
        } ?: throw TrackUnavailableException("Не удалось распознать трек")
        // Обложку из списка запоминаем сразу — чтобы очередь показывала её ещё до загрузки песни.
        result.thumbnailUrl?.takeIf { Artwork.isAllowed(it) }?.let { url ->
            synchronized(artworkCache) { if (artworkCache[trackId.toString()] == null) artworkCache[trackId.toString()] = url }
        }
        TrackInput(
            trackId = trackId.toString(),
            title = result.title.take(200),
            artist = result.artist?.take(100),
            durationMs = result.durationMs,
        )
    }

    /** Трек по ссылке из «Поделиться»: узнаём название, исполнителя и длительность. */
    suspend fun toTrackInput(link: SharedLink): TrackInput = withContext(Dispatchers.IO) {
        val (svc, url) = when (link) {
            is SharedLink.YouTube -> ServiceList.YouTube to "https://www.youtube.com/watch?v=${link.videoId}"
            is SharedLink.SoundCloud -> ServiceList.SoundCloud to link.url
        }
        val info = wrapErrors { StreamInfo.getInfo(svc, url) }
        val trackId = when (link) {
            is SharedLink.YouTube -> TrackId.youtube(link.videoId)
            is SharedLink.SoundCloud -> TrackId.soundcloud(info.id)
        } ?: throw TrackUnavailableException("Не удалось распознать трек")
        TrackInput(
            trackId = trackId.toString(),
            title = info.name.take(200),
            // У авто-каналов YouTube Music имя вида «Artist - Topic»
            artist = info.uploaderName?.removeSuffix(" - Topic")?.takeIf(String::isNotBlank)?.take(100),
            durationMs = info.duration.takeIf { it > 0 }?.times(1000),
        )
    }

    override suspend fun resolve(trackId: String): PlayableStream = withContext(Dispatchers.IO) {
        if (trackId == TestTrack.TRACK_ID) return@withContext TestTrack.stream
        val q = quality()
        val key = "$trackId|$q"
        synchronized(cache) { cache[key] }?.takeIf { System.currentTimeMillis() - it.at < CACHE_MS }?.let {
            return@withContext it.stream
        }
        val id = TrackId.parse(trackId) ?: throw TrackUnavailableException("Неверный трек")
        val svc = service(id.service)
        val url = wrapErrors { svc.streamLHFactory.getUrl(id.id) }
        val info = wrapErrors { StreamInfo.getInfo(svc, url) }

        val streams = info.audioStreams.filter { it.isUrl }
        val chosen = StreamSelector.choose(
            streams.mapIndexed { i, s ->
                StreamSelector.Candidate(
                    index = i,
                    format = when (s.format) {
                        MediaFormat.M4A -> StreamSelector.Format.M4A
                        MediaFormat.MP3 -> StreamSelector.Format.MP3
                        MediaFormat.OPUS, MediaFormat.WEBMA_OPUS -> StreamSelector.Format.OPUS
                        MediaFormat.WEBMA -> StreamSelector.Format.WEBMA
                        else -> StreamSelector.Format.OTHER
                    },
                    delivery = when (s.deliveryMethod) {
                        DeliveryMethod.PROGRESSIVE_HTTP -> StreamSelector.Delivery.PROGRESSIVE
                        DeliveryMethod.HLS -> StreamSelector.Delivery.HLS
                        else -> StreamSelector.Delivery.OTHER
                    },
                    // NewPipe отдаёт средний битрейт в кбит/с, а пиковый — в бит/с; берём средний
                    bitrate = if (s.averageBitrate > 0) s.averageBitrate * 1000 else s.bitrate.coerceAtLeast(0),
                    isOriginalTrack = s.audioTrackType == null || s.audioTrackType == AudioTrackType.ORIGINAL,
                )
            },
            q,
        ) ?: throw TrackUnavailableException("У этого трека нет подходящего звука")
        synchronized(labels) { labels[trackId] = StreamSelector.label(chosen) }

        pickImage(info.thumbnails, targetPx = 720)?.let { synchronized(artworkCache) { artworkCache[trackId] = it } }
        rememberRelated(trackId, id.service, info)
        val s = streams[chosen.index]
        val stream = PlayableStream(
            uri = Uri.parse(s.content),
            mimeType = if (chosen.delivery == StreamSelector.Delivery.HLS) MimeTypes.APPLICATION_M3U8 else null,
        )
        synchronized(cache) { cache[key] = Cached(stream, System.currentTimeMillis()) }
        stream
    }

    private val labels = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 100
    }

    /** Какой звук выбран для трека: «Opus · 160 кбит/с» (после загрузки). */
    fun qualityLabel(trackId: String): String? = synchronized(labels) { labels[trackId] }

    // ---------- Похожие треки (для автопродолжения и подборок) ----------

    private val relatedCache = object : LinkedHashMap<String, List<SearchResult>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SearchResult>>?) = size > 30
    }

    private fun rememberRelated(trackId: String, service: MusicService, info: StreamInfo) {
        val list = info.relatedItems.filterIsInstance<StreamInfoItem>()
            // только похожее на песни: от 1 до 10 минут (без многочасовых сборников и коротких роликов)
            .filter { it.duration <= 0 || it.duration in 60..600 }
            .filter { it.streamType != org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM }
            .take(25)
            .map { toResult(service, it) }
        synchronized(relatedCache) { relatedCache[trackId] = list }
    }

    /** Похожие треки: что сервис советует после этого трека. */
    suspend fun related(trackId: String): List<SearchResult> = withContext(Dispatchers.IO) {
        synchronized(relatedCache) { relatedCache[trackId] }?.let { return@withContext it }
        val id = TrackId.parse(trackId) ?: return@withContext emptyList()
        if (trackId == TestTrack.TRACK_ID) return@withContext emptyList()
        val svc = service(id.service)
        val info = wrapErrors { StreamInfo.getInfo(svc, wrapErrors { svc.streamLHFactory.getUrl(id.id) }) }
        rememberRelated(trackId, id.service, info)
        synchronized(relatedCache) { relatedCache[trackId] } ?: emptyList()
    }

    /** Адреса больших обложек, узнанные при получении потока (нужно для SoundCloud). */
    private val artworkCache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 100
    }

    /** Обложка трека: YouTube — сразу по id, SoundCloud — из уже полученных данных о треке. */
    /** Обложка трека, если её ещё нет в памяти (один запрос; для старых записей истории SoundCloud). */
    suspend fun fetchArtwork(trackId: String): String? = withContext(Dispatchers.IO) {
        artworkUrl(trackId)?.let { return@withContext it }
        val id = TrackId.parse(trackId) ?: return@withContext null
        val svc = service(id.service)
        val info = runCatching { StreamInfo.getInfo(svc, svc.streamLHFactory.getUrl(id.id)) }.getOrNull() ?: return@withContext null
        pickImage(info.thumbnails, targetPx = 720)?.also { synchronized(artworkCache) { artworkCache[trackId] = it } }
    }

    override fun artworkUrl(trackId: String): String? =
        Artwork.forTrackId(trackId) ?: synchronized(artworkCache) { artworkCache[trackId] }

    /** Картинка подходящего размера и только с разрешённого сервера. */
    private fun pickImage(images: List<Image>, targetPx: Int): String? =
        images.filter { Artwork.isAllowed(it.url) }
            .minByOrNull { img -> img.height.takeIf { it > 0 }?.let { kotlin.math.abs(it - targetPx) } ?: 10_000 }
            ?.url

    override fun invalidate(trackId: String) {
        synchronized(cache) { cache.keys.removeAll { it.startsWith("$trackId|") } }
    }

    /** Переводим ошибки библиотеки в понятные сообщения. */
    private inline fun <T> wrapErrors(block: () -> T): T = try {
        block()
    } catch (e: TrackUnavailableException) {
        throw e
    } catch (e: GeographicRestrictionException) {
        throw TrackUnavailableException("Трек недоступен в вашей стране", e)
    } catch (e: AgeRestrictedContentException) {
        throw TrackUnavailableException("Трек с ограничением 18+, его нельзя воспроизвести", e)
    } catch (e: PaidContentException) {
        throw TrackUnavailableException("Трек платный", e)
    } catch (e: ContentNotAvailableException) {
        throw TrackUnavailableException("Трек недоступен", e)
    } catch (e: ReCaptchaException) {
        throw TrackUnavailableException("YouTube временно ограничил запросы. Попробуйте позже", e)
    } catch (e: IOException) {
        throw TrackUnavailableException("Нет связи с сервисом. Проверьте интернет", e)
    } catch (e: Exception) {
        throw TrackUnavailableException("Не удалось получить трек", e)
    }

    private companion object {
        const val CACHE_MS = 60 * 60 * 1000L
    }
}

/** Имя исполнителя: без « - Topic» у авто-каналов YouTube. */
fun cleanArtistName(name: String): String = name.removeSuffix(" - Topic").trim().take(100)

/** Первый исполнитель из строки вида «A, B & C» / «A feat. B». */
fun mainArtist(name: String?): String? =
    name?.split(Regex(",| & | feat\\.? | ft\\.? | x | и ", RegexOption.IGNORE_CASE))?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let(::cleanArtistName)

private fun norm(s: String) = cleanArtistName(s).lowercase(Locale.ROOT)

/** Открываем страницы исполнителей только с YouTube и SoundCloud. */
fun isArtistUrl(service: MusicService, url: String): Boolean {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
    if (uri.scheme != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return when (service) {
        MusicService.YOUTUBE -> host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
        MusicService.SOUNDCLOUD -> host in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")
    }
}
