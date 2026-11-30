package io.github.glugchik.listentogether.sources

import java.net.URI

/**
 * Адреса обложек.
 *
 * Картинки грузим только по https и только с серверов YouTube и SoundCloud —
 * никаких произвольных адресов (их мог бы подсунуть кто-то из комнаты).
 */
object Artwork {
    private val ALLOWED_HOSTS = listOf("i.ytimg.com", "lh3.googleusercontent.com", "yt3.googleusercontent.com", "yt3.ggpht.com", "sndcdn.com")

    fun isAllowed(url: String?): Boolean {
        if (url == null) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun safe(url: String?): String? = url?.takeIf(::isAllowed)

    /**
     * Обложка YouTube строится прямо из videoId, без запросов и без изменения протокола.
     * У SoundCloud такого правила нет — её адрес приходит вместе с потоком (см. MusicSource).
     */
    fun forTrackId(trackId: String): String? {
        val id = TrackId.parse(trackId) ?: return null
        return when (id.service) {
            MusicService.YOUTUBE -> if (trackId == TestTrack.TRACK_ID) null else "https://i.ytimg.com/vi/${id.id}/hqdefault.jpg"
            MusicService.SOUNDCLOUD -> null
        }
    }

    /**
     * Картинка YouTube 4:3 с чёрными полосами сверху и снизу, а обложка песни — квадрат в центре.
     * Во сколько раз увеличить, чтобы полосы ушли за край.
     */
    fun cropScaleFor(url: String?): Float = if (url?.contains("i.ytimg.com") == true) 1.34f else 1f
}
