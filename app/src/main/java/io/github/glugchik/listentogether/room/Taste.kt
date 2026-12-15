package io.github.glugchik.listentogether.room

import kotlinx.serialization.Serializable

/** Песня в «общем вкусе»: только то, что нужно, чтобы поставить её в очередь. */
@Serializable
data class TasteTrack(val trackId: String, val title: String, val artist: String? = null)

/**
 * «Общий вкус»: каждый в комнате делится до 12 любимыми песнями (по желанию),
 * а приложение собирает из них подборку для всех. Сервер ничего не хранит — только пересылает.
 */
object Taste {
    const val MAX_TRACKS = 12
    const val MAX_TITLE = 60
    const val MAX_ARTIST = 40
    const val MIX_SIZE = 15
    private val FORBIDDEN = Regex("[\\u0000-\\u001F\\u007F-\\u009F\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    /** Песни для отправки: только правильные id, короткие названия без «невидимых» символов. */
    fun clean(tracks: List<TasteTrack>): List<TasteTrack> =
        tracks.mapNotNull { t ->
            if (!Validation.isValidTrackId(t.trackId)) return@mapNotNull null
            val title = cut(t.title, MAX_TITLE) ?: return@mapNotNull null
            TasteTrack(t.trackId, title, t.artist?.let { cut(it, MAX_ARTIST) })
        }.distinctBy { it.trackId }.take(MAX_TRACKS)

    private fun cut(s: String, max: Int): String? {
        val t = s.replace(FORBIDDEN, " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return null
        val cps = t.codePoints().limit(max.toLong()).toArray()
        return String(cps, 0, cps.size).trim().ifEmpty { null }
    }

    private fun songKey(t: TasteTrack) = norm(t.title) + "|" + norm(t.artist.orEmpty())
    private fun norm(s: String) = s.lowercase().removeSuffix(" - topic").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * Подборка из вкусов участников (порядок в каждом списке — от самой любимой).
     * 1) песни, которые есть у нескольких; 2) песни исполнителей, которые нравятся нескольким;
     * 3) по очереди лучшие песни каждого. Без повторов и без песен из [exclude].
     */
    fun mix(tastes: Map<String, List<TasteTrack>>, exclude: Set<String> = emptySet(), size: Int = MIX_SIZE): List<TasteTrack> {
        val lists = tastes.values.filter { it.isNotEmpty() }
        if (lists.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, TasteTrack>()
        val usedKeys = HashSet<String>()
        fun add(t: TasteTrack) {
            if (out.size >= size || t.trackId in exclude || t.trackId in out || songKey(t) in usedKeys) return
            out[t.trackId] = t; usedKeys += songKey(t)
        }

        // 1. Общие песни: сколько человек любят и насколько высоко в списках
        val songVotes = HashMap<String, Pair<Int, Int>>() // ключ → (человек, сумма мест)
        val firstOf = HashMap<String, TasteTrack>()
        lists.forEach { list ->
            list.distinctBy(::songKey).forEachIndexed { i, t ->
                val k = songKey(t)
                firstOf.putIfAbsent(k, t)
                val (n, r) = songVotes[k] ?: (0 to 0)
                songVotes[k] = (n + 1) to (r + i)
            }
        }
        songVotes.filter { it.value.first >= 2 }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Int>>> { it.value.first }.thenBy { it.value.second })
            .forEach { add(firstOf.getValue(it.key)) }

        // 2. Общие исполнители: их песни из всех списков, по очереди
        val artistPeople = HashMap<String, Int>()
        lists.forEach { list -> list.mapNotNull { it.artist?.let(::norm) }.filter { it.isNotEmpty() }.toSet().forEach { a -> artistPeople.merge(a, 1, Int::plus) } }
        val shared = artistPeople.filter { it.value >= 2 }.keys
        if (shared.isNotEmpty()) {
            val queues = lists.map { l -> ArrayDeque(l.filter { t -> t.artist?.let(::norm) in shared }) }
            roundRobin(queues, ::add) { out.size >= size }
        }

        // 3. Остальное — по очереди лучшее от каждого
        roundRobin(lists.map { ArrayDeque(it) }, ::add) { out.size >= size }
        return out.values.toList()
    }

    private fun roundRobin(queues: List<ArrayDeque<TasteTrack>>, add: (TasteTrack) -> Unit, full: () -> Boolean) {
        while (!full() && queues.any { it.isNotEmpty() }) {
            for (q in queues) {
                if (full()) return
                q.removeFirstOrNull()?.let(add)
            }
        }
    }
}
