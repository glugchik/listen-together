package io.github.glugchik.listentogether.sources

import java.net.URI
import java.net.URLDecoder

/** Ссылка на трек, полученная через «Поделиться». */
sealed interface SharedLink {
    data class YouTube(val videoId: String) : SharedLink
    /** Нормализованная ссылка на трек SoundCloud: только https, без параметров. */
    data class SoundCloud(val url: String) : SharedLink
}

/**
 * Разбор текста из «Поделиться». Принимаем только ссылки на треки YouTube / YouTube Music / SoundCloud.
 * Всё остальное (другие сайты, плейлисты, профили, странные адреса) — отклоняем.
 */
object ShareLinks {
    private val URL_RE = Regex("""https?://[^\s<>"']+""")
    private val YT_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val YT_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val SC_HOSTS = setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")
    private val SC_SEGMENT = Regex("^[0-9a-z_-]{1,100}$")
    private val SC_SHORT = Regex("^[0-9a-zA-Z]{1,40}$")
    private val SC_NOT_TRACKS = setOf("sets", "albums", "tracks", "reposts", "followers", "following", "likes", "popular-tracks", "discover", "search", "you", "stations")

    fun parse(text: String?): SharedLink? {
        if (text == null || text.length > 2000) return null
        return URL_RE.findAll(text).firstNotNullOfOrNull { parseUrl(it.value.trimEnd('.', ',', ')', '!', '?')) }
    }

    private fun parseUrl(raw: String): SharedLink? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https") || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) return null
        val host = uri.host?.lowercase() ?: return null
        val segments = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }

        if (host == "youtu.be") {
            return segments.singleOrNull()?.takeIf(YT_ID::matches)?.let(SharedLink::YouTube)
        }
        if (host in YT_HOSTS) {
            val id = when {
                segments == listOf("watch") -> queryParam(uri.rawQuery, "v")
                segments.size == 2 && segments[0] in setOf("shorts", "live", "embed") -> segments[1]
                else -> null
            }
            return id?.takeIf(YT_ID::matches)?.let(SharedLink::YouTube)
        }
        if (host == "on.soundcloud.com") {
            val code = segments.singleOrNull()?.takeIf(SC_SHORT::matches) ?: return null
            return SharedLink.SoundCloud("https://on.soundcloud.com/$code")
        }
        if (host in SC_HOSTS) {
            if (segments.size != 2) return null
            val (user, track) = segments
            if (!SC_SEGMENT.matches(user) || !SC_SEGMENT.matches(track) || track in SC_NOT_TRACKS) return null
            return SharedLink.SoundCloud("https://soundcloud.com/$user/$track")
        }
        return null
    }

    private fun queryParam(rawQuery: String?, name: String): String? =
        rawQuery?.split('&')?.firstNotNullOfOrNull { part ->
            val (k, v) = part.split('=', limit = 2).let { it[0] to it.getOrNull(1) }
            if (k == name && v != null) runCatching { URLDecoder.decode(v, "UTF-8") }.getOrNull() else null
        }
}
