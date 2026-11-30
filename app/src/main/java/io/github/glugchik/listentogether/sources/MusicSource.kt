package io.github.glugchik.listentogether.sources

import android.net.Uri
import androidx.media3.common.MimeTypes
import io.github.glugchik.listentogether.room.TrackInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.Image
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

/**
 * Поиск и получение звука с YouTube Music и SoundCloud через NewPipeExtractor.
 * Всё выполняется на телефоне: сервер комнат музыку не видит и не передаёт.
 */
class MusicSource(http: OkHttpClient) : TrackSource {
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

    suspend fun search(service: MusicService, query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim().take(200)
        if (q.isEmpty()) return@withContext emptyList()
        val filter = when (service) {
            MusicService.YOUTUBE -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
            MusicService.SOUNDCLOUD -> SoundcloudSearchQueryHandlerFactory.TRACKS
        }
        val svc = service(service)
        val info = wrapErrors { SearchInfo.getInfo(svc, svc.searchQHFactory.fromQuery(q, listOf(filter), "")) }
        info.relatedItems.filterIsInstance<StreamInfoItem>().take(30).map {
            SearchResult(
                service = service,
                url = it.url,
                title = it.name,
                artist = it.uploaderName?.takeIf(String::isNotBlank),
                durationMs = it.duration.takeIf { d -> d > 0 }?.times(1000),
                thumbnailUrl = pickImage(it.thumbnails, targetPx = 240),
            )
        }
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
        synchronized(cache) { cache[trackId] }?.takeIf { System.currentTimeMillis() - it.at < CACHE_MS }?.let {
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
                        MediaFormat.OPUS -> StreamSelector.Format.OPUS
                        MediaFormat.WEBMA, MediaFormat.WEBMA_OPUS -> StreamSelector.Format.WEBMA
                        else -> StreamSelector.Format.OTHER
                    },
                    delivery = when (s.deliveryMethod) {
                        DeliveryMethod.PROGRESSIVE_HTTP -> StreamSelector.Delivery.PROGRESSIVE
                        DeliveryMethod.HLS -> StreamSelector.Delivery.HLS
                        else -> StreamSelector.Delivery.OTHER
                    },
                    bitrate = s.averageBitrate,
                    isOriginalTrack = s.audioTrackType == null || s.audioTrackType == AudioTrackType.ORIGINAL,
                )
            },
        ) ?: throw TrackUnavailableException("У этого трека нет подходящего звука")

        pickImage(info.thumbnails, targetPx = 720)?.let { synchronized(artworkCache) { artworkCache[trackId] = it } }
        val s = streams[chosen.index]
        val stream = PlayableStream(
            uri = Uri.parse(s.content),
            mimeType = if (chosen.delivery == StreamSelector.Delivery.HLS) MimeTypes.APPLICATION_M3U8 else null,
        )
        synchronized(cache) { cache[trackId] = Cached(stream, System.currentTimeMillis()) }
        stream
    }

    /** Адреса больших обложек, узнанные при получении потока (нужно для SoundCloud). */
    private val artworkCache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 100
    }

    /** Обложка трека: YouTube — сразу по id, SoundCloud — из уже полученных данных о треке. */
    override fun artworkUrl(trackId: String): String? =
        Artwork.forTrackId(trackId) ?: synchronized(artworkCache) { artworkCache[trackId] }

    /** Картинка подходящего размера и только с разрешённого сервера. */
    private fun pickImage(images: List<Image>, targetPx: Int): String? =
        images.filter { Artwork.isAllowed(it.url) }
            .minByOrNull { img -> img.height.takeIf { it > 0 }?.let { kotlin.math.abs(it - targetPx) } ?: 10_000 }
            ?.url

    override fun invalidate(trackId: String) {
        synchronized(cache) { cache.remove(trackId) }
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
