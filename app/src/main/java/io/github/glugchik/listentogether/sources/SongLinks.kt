package io.github.glugchik.listentogether.sources

import io.github.glugchik.listentogether.room.InviteLinks
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Песня из ссылки Unison: id трека, название и исполнитель (только как текст), обложка SoundCloud. */
data class SongLink(
    val trackId: String,
    val title: String?,
    val artist: String?,
    val artworkUrl: String?,
)

/**
 * Ссылка «Поделиться песней»: https://<наш сервер>/t/yt/<videoId>?t=<название>&a=<исполнитель>
 * (у SoundCloud: /t/sc/<id>, плюс c=<файл обложки на i1.sndcdn.com> и p=<пользователь/песня>).
 * С Unison ссылка открывает приложение, без него — страницу песни на сервере.
 * Ничего не хранится: всё нужное уже в ссылке. Принимаем только наш адрес и строгий формат.
 */
object SongLinks {
    private const val MAX_LINK = 1500
    private const val MAX_TITLE = 200
    private const val MAX_ARTIST = 100
    private val PATH = Regex("^/t/(yt|sc)/([A-Za-z0-9_-]{1,20})/?$")
    private val APP_PATH = Regex("^/(yt|sc)/([A-Za-z0-9_-]{1,20})/?$")
    private val SC_ART = Regex("^(?:artworks|avatars)-[A-Za-z0-9_-]{1,120}\\.(?:jpg|png)$")
    private val SC_SEGMENT = Regex("^[0-9a-z_-]{1,100}$")
    private val CONTROL = Regex("[\\u0000-\\u001f\\u007f-\\u009f\\u200b-\\u200f\\u202a-\\u202e\\u2066-\\u2069]")
    private val URL_RE = Regex("""(?:https://|unison://)[^\s<>"']+""")

    /** Ссылка для «Поделиться»; null — у трека неправильный id. */
    fun linkFor(trackId: String, title: String?, artist: String?, artworkUrl: String? = null, pageUrl: String? = null): String? {
        val id = TrackId.parse(trackId) ?: return null
        val kind = if (id.service == MusicService.YOUTUBE) "yt" else "sc"
        val params = buildList {
            clean(title, MAX_TITLE)?.let { add("t" to it) }
            clean(artist, MAX_ARTIST)?.let { add("a" to it) }
            if (kind == "sc") {
                scArtFile(artworkUrl)?.let { add("c" to it) }
                scPermalink(pageUrl)?.let { add("p" to it) }
            }
        }
        val query = params.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        return "https://${InviteLinks.HOST}/t/$kind/${id.id}" + if (query.isEmpty()) "" else "?$query"
    }

    /** Ищем ссылку на песню в тексте (например, «Название\nссылка» из мессенджера). */
    fun findIn(text: String?): SongLink? {
        if (text == null || text.length > 3000) return null
        return URL_RE.findAll(text).firstNotNullOfOrNull { parse(it.value) }
    }

    /** Песня из ссылки или null, если ссылка не наша / данные неправильные. */
    fun parse(link: String?): SongLink? {
        val raw = link?.trim() ?: return null
        if (raw.length > MAX_LINK) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.userInfo != null) return null
        val match = when {
            uri.scheme.equals("https", true) && uri.host.equals(InviteLinks.HOST, true) && uri.port == -1 ->
                PATH.find(uri.rawPath ?: "")
            uri.scheme.equals("unison", true) && uri.host.equals("t", true) ->
                APP_PATH.find(uri.rawPath ?: "")
            else -> null
        } ?: return null
        val (kind, rawId) = match.destructured
        val trackId = (if (kind == "yt") TrackId.youtube(rawId) else TrackId.soundcloud(rawId)) ?: return null
        val q = query(uri.rawQuery)
        val art = if (kind == "sc") q["c"]?.takeIf(SC_ART::matches)?.let { "https://i1.sndcdn.com/$it" } else null
        return SongLink(
            trackId = trackId.toString(),
            title = clean(q["t"], MAX_TITLE),
            artist = clean(q["a"], MAX_ARTIST),
            artworkUrl = art?.takeIf(Artwork::isAllowed),
        )
    }

    /** Текст: без управляющих и «невидимых» символов, без лишних пробелов, с ограничением длины. */
    internal fun clean(v: String?, max: Int): String? {
        val s = v?.replace(CONTROL, " ")?.replace(Regex("\\s+"), " ")?.trim()
        if (s.isNullOrEmpty()) return null
        val cps = s.codePoints().limit(max.toLong()).toArray()
        return String(cps, 0, cps.size)
    }

    /** Файл обложки SoundCloud (только i1.sndcdn.com и похожие, только имя файла). */
    internal fun scArtFile(url: String?): String? {
        if (url == null || !Artwork.isAllowed(url)) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.host?.lowercase()?.endsWith("sndcdn.com") != true) return null
        return uri.rawPath?.trimStart('/')?.takeIf(SC_ART::matches)
    }

    /** «пользователь/песня» из адреса страницы SoundCloud. */
    internal fun scPermalink(url: String?): String? {
        val uri = runCatching { URI(url ?: return null) }.getOrNull() ?: return null
        if (uri.host?.lowercase() !in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")) return null
        val parts = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }
        return parts.takeIf { it.size == 2 && it.all(SC_SEGMENT::matches) }?.joinToString("/")
    }

    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    private fun query(raw: String?): Map<String, String> =
        raw.orEmpty().split('&').mapNotNull { part ->
            val (k, v) = part.split('=', limit = 2).let { it[0] to (it.getOrNull(1) ?: return@mapNotNull null) }
            runCatching { k to URLDecoder.decode(v, "UTF-8") }.getOrNull()
        }.toMap()
}
