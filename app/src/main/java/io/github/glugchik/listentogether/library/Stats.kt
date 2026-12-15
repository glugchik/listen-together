package io.github.glugchik.listentogether.library

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Сколько раз и сколько времени слушали песню за один день. */
@Serializable
data class DayCount(val plays: Int = 0, val ms: Long = 0)

/**
 * Статистика прослушиваний — только на этом телефоне, никуда не отправляется.
 * Храним по дням: день (номер дня от 1970 г.) → песня → сколько раз и сколько минут. Плюс название/исполнитель песни.
 */
@Serializable
data class StatsData(
    val version: Int = 1,
    val days: Map<Long, Map<String, DayCount>> = emptyMap(),
    val tracks: Map<String, SavedTrack> = emptyMap(),
)

enum class StatsPeriod(val title: String, val days: Long?) {
    WEEK("Неделя", 7), MONTH("Месяц", 30), YEAR("Год", 365), ALL("Всё", null)
}

data class TrackStat(val track: SavedTrack, val plays: Int, val ms: Long)
data class ArtistStat(val name: String, val plays: Int, val ms: Long, val topTrack: SavedTrack)

data class StatsSummary(
    val period: StatsPeriod,
    val totalMs: Long,
    val plays: Int,
    val uniqueTracks: Int,
    val uniqueArtists: Int,
    val topTracks: List<TrackStat>,
    val topArtists: List<ArtistStat>,
    /** Минуты по дням для графика (последние 7 или 30 дней; для года/всего — по месяцам). */
    val chart: List<Pair<String, Long>>,
    /** Самый «музыкальный» день. */
    val bestDay: Pair<Long, Long>?,
    /** Дней подряд со слушанием (до сегодня включительно). */
    val streak: Int,
)

/**
 * Логика без Android: копим время, засчитываем прослушивание, считаем итоги.
 * Прослушивание засчитывается после [PLAY_AFTER_MS] звучания одной песни (как у стримингов).
 */
class Stats(initial: StatsData = StatsData(), private val persist: (StatsData) -> Unit = {}) {
    private val _data = MutableStateFlow(trim(initial, null))
    val data: StateFlow<StatsData> = _data.asStateFlow()

    /** Песня прозвучала ещё [ms] миллисекунд. [countPlay] — один раз за включение, когда набралось 30 с. */
    fun addListening(track: SavedTrack, day: Long, ms: Long, countPlay: Boolean) {
        val t = Library.clean(track) ?: return
        if (ms <= 0 && !countPlay) return
        val d = _data.value
        val dayMap = d.days[day].orEmpty()
        val old = dayMap[t.trackId] ?: DayCount()
        val updated = DayCount(old.plays + if (countPlay) 1 else 0, old.ms + ms.coerceIn(0, MAX_STEP_MS))
        val known = d.tracks[t.trackId]
        val meta = if (known == null || (known.artworkUrl == null && t.artworkUrl != null)) t else known
        val next = d.copy(
            days = d.days + (day to (dayMap + (t.trackId to updated))),
            tracks = d.tracks + (t.trackId to meta),
        )
        _data.value = trim(next, day)
        persist(_data.value)
    }

    fun clear() {
        _data.value = StatsData()
        persist(_data.value)
    }

    fun summary(period: StatsPeriod, today: Long): StatsSummary = summarize(_data.value, period, today)

    companion object {
        const val PLAY_AFTER_MS = 30_000L
        const val KEEP_DAYS = 800L
        const val MAX_TRACKS_PER_DAY = 300
        private const val MAX_STEP_MS = 60_000L
        private val MONTHS = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

        /** Обрезаем старое и слишком большое; песни, которых нет ни в одном дне, забываем. */
        fun trim(d: StatsData, today: Long?): StatsData {
            val newest = today ?: d.days.keys.maxOrNull() ?: return d
            val days = d.days.filterKeys { it > newest - KEEP_DAYS && it <= newest + 1 }
                .mapValues { (_, m) ->
                    if (m.size <= MAX_TRACKS_PER_DAY) m
                    else m.entries.sortedByDescending { it.value.ms }.take(MAX_TRACKS_PER_DAY).associate { it.key to it.value }
                }
            if (days.size == d.days.size && days.values.sumOf { it.size } == d.days.values.sumOf { it.size }) return d
            val used = days.values.flatMap { it.keys }.toSet()
            return d.copy(days = days, tracks = d.tracks.filterKeys { it in used })
        }

        fun summarize(d: StatsData, period: StatsPeriod, today: Long): StatsSummary {
            val from = period.days?.let { today - it + 1 } ?: Long.MIN_VALUE
            val inRange = d.days.filterKeys { it in from..today }
            val perTrack = HashMap<String, DayCount>()
            inRange.values.forEach { m -> m.forEach { (id, c) -> perTrack.merge(id, c) { a, b -> DayCount(a.plays + b.plays, a.ms + b.ms) } } }
            val counted = perTrack.filter { it.value.plays > 0 || it.value.ms >= PLAY_AFTER_MS }
            val tracks = counted.mapNotNull { (id, c) -> d.tracks[id]?.let { TrackStat(it, c.plays, c.ms) } }
            val topTracks = tracks.sortedWith(compareByDescending<TrackStat> { it.plays }.thenByDescending { it.ms }).take(50)
            val byArtist = tracks.filter { !it.track.artist.isNullOrBlank() }.groupBy { normArtist(it.track.artist!!) }
            val topArtists = byArtist.values.map { list ->
                val best = list.maxBy { it.plays * 1_000_000L + it.ms / 1000 }
                ArtistStat(best.track.artist!!, list.sumOf { it.plays }, list.sumOf { it.ms }, best.track)
            }.sortedWith(compareByDescending<ArtistStat> { it.ms }.thenByDescending { it.plays }).take(30)

            val dayTotals = inRange.mapValues { (_, m) -> m.values.sumOf { it.ms } }
            val chart = when (period) {
                StatsPeriod.WEEK, StatsPeriod.MONTH -> (from..today).map { day -> dayLabel(day, period) to (dayTotals[day] ?: 0L) }
                else -> {
                    val months = dayTotals.entries.groupBy { monthKey(it.key) }.mapValues { e -> e.value.sumOf { it.value } }
                    val last = monthKey(today)
                    val count = if (period == StatsPeriod.YEAR) 12 else (months.keys.minOrNull()?.let { last - it + 1 }?.toInt() ?: 1).coerceIn(1, 24)
                    (count - 1 downTo 0).map { back -> val k = last - back; MONTHS[(k % 12).toInt()] to (months[k] ?: 0L) }
                }
            }
            var streak = 0
            while ((d.days[today - streak]?.values?.sumOf { it.ms } ?: 0L) > 0) streak++
            return StatsSummary(
                period = period,
                totalMs = dayTotals.values.sum(),
                plays = counted.values.sumOf { it.plays },
                uniqueTracks = counted.size,
                uniqueArtists = byArtist.size,
                topTracks = topTracks,
                topArtists = topArtists,
                chart = chart,
                bestDay = dayTotals.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.toPair(),
                streak = streak,
            )
        }

        private fun normArtist(a: String) = a.lowercase().removeSuffix(" - topic").trim()

        /** Номер месяца с 1970 г. */
        private fun monthKey(day: Long): Long {
            val date = java.time.LocalDate.ofEpochDay(day)
            return (date.year - 1970) * 12L + (date.monthValue - 1)
        }

        private fun dayLabel(day: Long, period: StatsPeriod): String {
            val date = java.time.LocalDate.ofEpochDay(day)
            return if (period == StatsPeriod.WEEK) listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")[date.dayOfWeek.value - 1]
            else date.dayOfMonth.toString()
        }

        fun dateText(day: Long): String {
            val date = java.time.LocalDate.ofEpochDay(day)
            return "${date.dayOfMonth} ${MONTHS[date.monthValue - 1]}"
        }
    }
}

/** Файл `stats.json` в личной папке приложения; пишем не чаще раза в 5 с и атомарно. */
class StatsFile(dir: File, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(dir, "stats.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private var pending: Job? = null
    @Volatile private var latest: StatsData? = null

    fun load(): StatsData = runCatching {
        json.decodeFromString(StatsData.serializer(), file.readFully().decodeToString())
    }.getOrDefault(StatsData())

    /** Статистика меняется каждые 5 с, поэтому не откладываем запись бесконечно: пишем последнее раз в 5 с. */
    fun save(data: StatsData) {
        latest = data
        if (pending?.isActive == true) return
        pending = scope.launch(io) {
            delay(5_000)
            val snapshot = latest ?: return@launch
            val bytes = json.encodeToString(StatsData.serializer(), snapshot).encodeToByteArray()
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
            }
        }
    }
}
