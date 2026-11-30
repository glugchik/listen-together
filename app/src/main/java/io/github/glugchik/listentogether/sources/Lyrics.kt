package io.github.glugchik.listentogether.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.abs

/** Строка синхронного текста: с какой миллисекунды песни она звучит. */
data class LyricLine(val timeMs: Long, val text: String)

/** Текст песни: синхронный (по строкам), обычный или пометка «без слов». */
data class Lyrics(
    val synced: List<LyricLine>? = null,
    val plain: String? = null,
    val instrumental: Boolean = false,
) {
    val isEmpty get() = synced.isNullOrEmpty() && plain.isNullOrBlank() && !instrumental

    /** Номер строки, которая звучит на этой позиции (-1 — ещё до первой). */
    fun lineAt(positionMs: Long): Int {
        val lines = synced ?: return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}

/** Разбор формата LRC: «[01:23.45]текст». Отдельно от сети, чтобы проверять тестами. */
object LrcParser {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private const val MAX_LINES = 2000
    private const val MAX_LINE_LENGTH = 300

    fun parse(lrc: String): List<LyricLine> {
        // [offset:+500] — текст нужно показывать на 0,5 с раньше
        val offset = OFFSET.find(lrc)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val out = ArrayList<LyricLine>()
        for (raw in lrc.lineSequence()) {
            val stamps = mutableListOf<Long>()
            var rest = raw.trim()
            // у строки может быть несколько отметок времени: «[00:10.00][01:20.00]припев»
            while (true) {
                val m = TIME.matchAt(rest, 0) ?: break
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val fracStr = m.groupValues[3]
                val frac = when (fracStr.length) {
                    0 -> 0L
                    1 -> fracStr.toLong() * 100
                    2 -> fracStr.toLong() * 10
                    else -> fracStr.take(3).toLong()
                }
                if (sec < 60) stamps += (min * 60 + sec) * 1000 + frac
                rest = rest.substring(m.range.last + 1)
            }
            if (stamps.isEmpty()) continue // метаданные вроде [ar:...] и пустые строки без времени
            // только обычный текст, без разметки; слишком длинное обрезаем
            val text = rest.trim().take(MAX_LINE_LENGTH)
            stamps.forEach { out += LyricLine((it - offset).coerceAtLeast(0), text) }
            if (out.size >= MAX_LINES) break
        }
        return out.sortedBy { it.timeMs }
    }
}

/** Приводим название и исполнителя к виду, по которому LRCLIB найдёт песню. */
object LyricsQuery {
    private val JUNK = Regex(
        """\s*[(\[](official\s*(music\s*)?(video|audio|lyric(s)?\s*video|visualizer)|lyrics?|lyric video|audio|hd|hq|4k|mv|m/v|clip|клип|премьера.*?|remaster(ed)?(\s*\d{4})?|\d{4}\s*remaster(ed)?|explicit|radio edit|edit|prod\.?[^)\]]*)[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT = Regex("""\s*[(\[]?\s*(feat\.?|ft\.?|featuring)\s+[^)\]]*[)\]]?""", RegexOption.IGNORE_CASE)

    fun cleanTitle(title: String, artist: String?): String {
        var t = title
        // YouTube: «Исполнитель - Песня» → «Песня»
        if (artist != null) {
            val prefix = Regex("^" + Regex.escape(artist.trim()) + """\s*[-–—:]\s*""", RegexOption.IGNORE_CASE)
            t = t.replace(prefix, "")
        }
        t = t.replace(JUNK, "").replace(FEAT, "")
        return t.replace(Regex("""\s{2,}"""), " ").trim().trim('-', '–', '—', ' ').ifEmpty { title.trim() }
    }

    fun cleanArtist(artist: String?): String? = mainArtist(artist)
}

/**
 * Тексты песен из LRCLIB (lrclib.net) — бесплатный открытый сервис, без ключей и аккаунтов.
 * Запрос уходит только когда вы открываете текст; адрес — только lrclib.net по https.
 */
class LyricsClient(private val http: OkHttpClient) {
    @Serializable
    private data class Record(
        val trackName: String? = null,
        val artistName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val cache = object : LinkedHashMap<String, Lyrics>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics>?) = size > 50
    }

    private fun url(path: String, vararg params: Pair<String, String?>): HttpUrl {
        val b = HttpUrl.Builder().scheme("https").host("lrclib.net").addPathSegments(path)
        params.forEach { (k, v) -> if (!v.isNullOrBlank()) b.addQueryParameter(k, v.take(200)) }
        return b.build()
    }

    /** null — не найдено (404); иначе тело ответа (не больше [MAX_BODY]). */
    private fun fetch(url: HttpUrl): String? {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw java.io.IOException("lrclib ${r.code}")
            val body = r.body.source()
            body.request(MAX_BODY + 1)
            if (body.buffer.size > MAX_BODY) throw java.io.IOException("lrclib response too large")
            return body.buffer.readUtf8()
        }
    }

    private fun Record.toLyrics() = Lyrics(
        synced = syncedLyrics?.let(LrcParser::parse)?.takeIf { it.isNotEmpty() },
        plain = plainLyrics?.take(MAX_PLAIN)?.takeIf { it.isNotBlank() },
        instrumental = instrumental,
    )

    suspend fun get(trackId: String, title: String, artist: String?, durationMs: Long?): Lyrics = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[trackId] }?.let { return@withContext it }
        val name = LyricsQuery.cleanTitle(title, artist)
        val who = LyricsQuery.cleanArtist(artist)
        val seconds = durationMs?.let { it / 1000 }

        // 1) точное совпадение: исполнитель + название + длительность
        val exact = if (who != null && seconds != null) {
            fetch(url("api/get", "artist_name" to who, "track_name" to name, "duration" to seconds.toString()))
                ?.let { json.decodeFromString(Record.serializer(), it) }
        } else null

        // 2) поиск: сначала по исполнителю и названию, потом общим запросом
        val record = exact?.takeIf { it.syncedLyrics != null || it.instrumental }
            ?: best(search(url("api/search", "track_name" to name, "artist_name" to who)), seconds)
            ?: best(search(url("api/search", "q" to listOfNotNull(who, name).joinToString(" "))), seconds)
            ?: exact

        val lyrics = record?.toLyrics() ?: Lyrics()
        synchronized(cache) { cache[trackId] = lyrics }
        lyrics
    }

    private fun search(url: HttpUrl): List<Record> =
        fetch(url)?.let {
            runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Record.serializer()), it) }
                .onFailure { e -> if (io.github.glugchik.listentogether.BuildConfig.DEBUG) android.util.Log.w("Lyrics", "decode failed", e) }
                .getOrNull()
        }?.take(20).orEmpty()

    /** Лучший результат: длительность близко к нашей, синхронный текст важнее обычного. */
    private fun best(list: List<Record>, seconds: Long?): Record? =
        list.filter { seconds == null || it.duration == null || abs(it.duration - seconds) <= 6 }
            .sortedWith(compareBy<Record>({ if (it.syncedLyrics != null) 0 else if (it.plainLyrics != null) 1 else 2 }, { abs((it.duration ?: 0.0) - (seconds ?: 0)) }))
            .firstOrNull { it.syncedLyrics != null || it.plainLyrics != null || it.instrumental }

    companion object {
        /** Общее имя приложения — без личных данных. */
        private const val USER_AGENT = "ListenTogether/1.0 (Android)"
        private const val MAX_BODY = 512L * 1024
        private const val MAX_PLAIN = 20_000
    }
}
