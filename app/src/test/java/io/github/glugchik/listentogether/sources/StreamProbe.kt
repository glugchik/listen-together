package io.github.glugchik.listentogether.sources

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit

/**
 * Замер надёжности получения звука (не часть обычных тестов: ходит в интернет).
 * Запуск: LT_PROBE=1 ./gradlew :app:testDebugUnitTest --tests '*StreamProbe*'
 * Для каждой песни: поиск → данные песни → выбор звука → скачивание начала, середины (перемотка) и, у части песен, всего файла.
 */
class StreamProbe {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private val ytQueries = listOf(
        "the weeknd blinding lights", "daft punk one more time", "linkin park numb", "eminem lose yourself",
        "billie eilish bad guy", "imagine dragons believer", "dua lipa levitating", "kendrick lamar humble",
        "onda andar xs", "macan asphalt 8", "miyagi minor", "скриптонит положение", "travis scott sicko mode",
        "arctic monkeys do i wanna know", "queen bohemian rhapsody", "drake gods plan", "rihanna diamonds",
        "nirvana smells like teen spirit", "post malone circles", "kino gruppa krovi", "lady gaga poker face",
        "pharrell happy", "coldplay yellow", "playboi carti magnolia", "frank ocean nights",
    )
    private val scQueries = listOf(
        "lofi hip hop", "phonk", "drum and bass mix", "travis scott", "playboi carti", "пошлая молли",
        "deep house", "uk garage", "jersey club", "hyperpop", "trap beat", "ambient", "techno", "synthwave", "rage beat",
    )

    data class Row(val svc: String, val q: String, val stage: String, val ms: Long, val note: String)

    @Test
    fun probe() {
        assumeTrue(System.getenv("LT_PROBE") == "1")
        NewPipe.init(NewPipeDownloader(http))
        val rows = mutableListOf<Row>()
        ytQueries.forEachIndexed { i, q -> rows += one(ServiceList.YouTube, "yt", q, listOf("music_songs"), full = i < 6) }
        scQueries.forEachIndexed { i, q -> rows += one(ServiceList.SoundCloud, "sc", q, listOf("tracks"), full = i < 3) }
        println("\n===== ИТОГ =====")
        rows.forEach { println("${it.svc} | ${it.q.padEnd(34)} | ${it.stage.padEnd(8)} | ${it.ms.toString().padStart(6)} мс | ${it.note}") }
        val bad = rows.filter { it.stage != "ok" }
        println("Всего ${rows.size}, проблем ${bad.size}")
    }

    private fun one(svc: StreamingService, tag: String, q: String, filter: List<String>, full: Boolean): Row {
        val t0 = System.currentTimeMillis()
        val item = try {
            val ex = svc.getSearchExtractor(q, filter, "")
            ex.fetchPage()
            ex.initialPage.items.filterIsInstance<StreamInfoItem>().firstOrNull() ?: return Row(tag, q, "search", ms(t0), "пусто")
        } catch (e: Exception) { return Row(tag, q, "search", ms(t0), e.javaClass.simpleName + ": " + e.message?.take(80)) }
        val t1 = System.currentTimeMillis()
        val info = try { StreamInfo.getInfo(svc, item.url) } catch (e: Exception) {
            return Row(tag, q, "info", ms(t1), e.javaClass.simpleName + ": " + e.message?.take(100))
        }
        val infoMs = ms(t1)
        val audio = info.audioStreams.filter { it.isUrl }
        val s = pick(audio) ?: return Row(tag, q, "nostream", infoMs, "аудио: ${audio.size}, видео: ${info.videoStreams.size}")
        val desc = "${s.format?.name}/${s.deliveryMethod}/${s.averageBitrate}k"
        if (s.deliveryMethod == DeliveryMethod.HLS) {
            val r = get(s.content, null, 64 * 1024)
            return Row(tag, q, if (r.code in 200..299) "ok" else "hls", infoMs, "$desc info=${infoMs}мс hls ${r.code} ${r.kbps}КБ/с")
        }
        val head = get(s.content, "bytes=0-", 512 * 1024)
        if (head.code !in 200..299) return Row(tag, q, "start", infoMs, "$desc HTTP ${head.code}")
        val len = head.total
        val mid = if (len > 2_000_000) get(s.content, "bytes=${len / 2}-", 256 * 1024) else head
        if (mid.code !in 200..299) return Row(tag, q, "seek", infoMs, "$desc seek HTTP ${mid.code}")
        var fullNote = ""
        if (full) {
            val f = get(s.content, "bytes=0-", Long.MAX_VALUE)
            fullNote = " весь: ${f.code} ${f.read / 1024}/${len / 1024}КБ ${f.kbps}КБ/с ${f.err}"
            if (f.read < len) return Row(tag, q, "full", infoMs, "$desc$fullNote")
        }
        return Row(tag, q, "ok", infoMs, "$desc info=${infoMs}мс start ${head.kbps}КБ/с ttfb=${head.ttfb}мс seek ${mid.kbps}КБ/с$fullNote")
    }

    private fun pick(a: List<AudioStream>): AudioStream? = a.sortedWith(
        compareBy<AudioStream>({ if (it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP) 0 else 1 },
            { if (it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.OPUS) 0 else 1 }, { -it.averageBitrate }),
    ).firstOrNull()

    data class Got(val code: Int, val read: Long, val total: Long, val kbps: Long, val ttfb: Long, val err: String)

    private fun get(url: String, range: String?, limit: Long): Got {
        val b = Request.Builder().url(url).header("User-Agent", NewPipeDownloader.USER_AGENT)
        if (range != null) b.header("Range", range)
        val t = System.currentTimeMillis()
        return try {
            http.newCall(b.build()).execute().use { r ->
                val ttfb = System.currentTimeMillis() - t
                val total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: r.body.contentLength()
                if (!r.isSuccessful) return Got(r.code, 0, total, 0, ttfb, "")
                val src = r.body.byteStream(); val buf = ByteArray(64 * 1024); var n = 0L; var err = ""
                val t2 = System.currentTimeMillis()
                try { while (n < limit) { val k = src.read(buf); if (k < 0) break; n += k } } catch (e: Exception) { err = e.javaClass.simpleName }
                val dt = (System.currentTimeMillis() - t2).coerceAtLeast(1)
                Got(r.code, n, total, n / dt, ttfb, err)
            }
        } catch (e: Exception) { Got(-1, 0, 0, 0, 0, e.javaClass.simpleName) }
    }

    private fun ms(t: Long) = System.currentTimeMillis() - t
}
