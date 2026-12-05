package io.github.glugchik.listentogether.player

import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.room.TrackInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Повтор: выключен, весь список, одна песня. */
enum class RepeatMode { OFF, ALL, ONE }

/** То, чего нет в состоянии комнаты: откуда играет музыка, перемешивание, повтор. */
data class LocalExtras(
    /** Название списка, из которого играет музыка («Любимые», «Поиск: …»), или null. */
    val contextName: String? = null,
    /** Сколько первых треков в очереди добавлено вручную («В очередь»). */
    val manualCount: Int = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val hasPrevious: Boolean = false,
)

/**
 * Прослушивание «для себя» — по принципу больших стримингов:
 *
 * - нажали песню в списке (поиск, плейлист, любимые) → она играет сразу, а дальше идут
 *   следующие песни этого же списка («контекст»);
 * - «В очередь» → песня попадает в ручную очередь, которая играет раньше продолжения списка;
 * - «Назад» → если песня играет больше 3 с, начинается заново, иначе — предыдущая песня;
 * - перемешивание и повтор (весь список / одна песня).
 *
 * Состояние отдаётся в том же виде, что у комнаты (RoomState): queue = ручная очередь + остаток списка.
 */
class LocalPlayback(
    private val clock: () -> Long,
    private val maxQueue: Int = 500,
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
) {
    private val _state = MutableStateFlow<RoomState?>(null)
    val state: StateFlow<RoomState?> = _state.asStateFlow()

    private val _extras = MutableStateFlow(LocalExtras())
    val extras: StateFlow<LocalExtras> = _extras.asStateFlow()

    private var current: QueueItem? = null
    private var positionMs = 0L
    private var isPlaying = false
    private var updatedAt = 0L

    /** Ручная очередь («В очередь», «Играть следующим»). */
    private var manual = listOf<QueueItem>()
    /** Что осталось сыграть из списка, в порядке воспроизведения. */
    private var context = listOf<QueueItem>()
    /** Весь список в исходном порядке (для повтора и выключения перемешивания). */
    private var contextAll = listOf<QueueItem>()
    /** Индекс в contextAll последней песни из списка, которая стала текущей. */
    private var contextIndex = -1
    private var contextName: String? = null
    /** Номер списка: фоновое дополнение (см. [appendToContext]) не должно попасть в другой список. */
    var contextId = 0L
        private set

    /** Что уже играло — для кнопки «Назад». */
    private var played = listOf<QueueItem>()

    private var shuffle = false
    private var repeat = RepeatMode.OFF

    private fun newId() = UUID.randomUUID().toString().replace("-", "").take(16)
    private fun item(t: TrackInput) = QueueItem(newId(), t.trackId, t.title, t.artist, t.durationMs, addedBy = ME)
    private fun copyOf(q: QueueItem) = q.copy(id = newId())

    private fun publish() {
        val cur = current
        _state.value = if (cur == null && manual.isEmpty() && context.isEmpty()) {
            null
        } else {
            RoomState(
                code = "",
                controlMode = ControlMode.ALL,
                hasPassword = false,
                current = cur,
                positionMs = positionMs,
                isPlaying = isPlaying && cur != null,
                updatedAt = updatedAt,
                serverTime = clock(),
                queue = manual + context,
                members = emptyList(),
            )
        }
        _extras.value = LocalExtras(contextName, manual.size, shuffle, repeat, played.isNotEmpty())
    }

    /** Сменить текущую песню (позиция с нуля). */
    private fun setCurrent(next: QueueItem?, play: Boolean, rememberPrevious: Boolean = true) {
        val old = current
        if (rememberPrevious && old != null) played = (played + old).takeLast(MAX_PREVIOUS)
        current = next
        positionMs = 0
        isPlaying = play && next != null
        updatedAt = clock()
        next?.let { n -> contextAll.indexOfFirst { it.id == n.id }.takeIf { it >= 0 }?.let { contextIndex = it } }
    }

    // ---------- Запуск списка ----------

    /**
     * Включить песню из списка: она играет сразу, дальше идут следующие песни этого списка.
     * Ручная очередь сохраняется.
     */
    fun playFrom(tracks: List<TrackInput>, index: Int, name: String?) {
        if (tracks.isEmpty()) return
        val all = tracks.take(maxQueue + 1).map(::item)
        val start = index.coerceIn(0, all.lastIndex)
        contextId++
        contextAll = all
        contextName = name
        contextIndex = start
        val rest = all.drop(start + 1)
        context = if (shuffle) (all.take(start) + rest).shuffled(random) else rest
        setCurrent(all[start], play = true)
        publish()
    }

    /** Очередь кончилась на этой песне: дальше играть нечего (самое время для похожих треков). */
    val needsMore: Boolean get() = current != null && manual.isEmpty() && context.isEmpty()

    /**
     * Автопродолжение: очередь закончилась — ставим похожие треки как новый список
     * (текущая песня продолжает играть, похожие пойдут после неё).
     */
    fun continueWith(name: String, tracks: List<TrackInput>) {
        if (!needsMore || tracks.isEmpty()) return
        val items = tracks.take(maxQueue).map(::item)
        contextId++
        contextName = name
        contextAll = items
        contextIndex = -1
        context = if (shuffle) items.shuffled(random) else items
        publish()
    }

    /** Уточнить название текущего списка (например, узнали точное имя исполнителя). */
    fun renameContext(id: Long, name: String) {
        if (id != contextId) return
        contextName = name
        publish()
    }

    /** Дополнить текущий список в конце (например, треки SoundCloud, id которых узнали позже). */
    fun appendToContext(id: Long, tracks: List<TrackInput>) {
        if (id != contextId || tracks.isEmpty()) return
        val room = maxQueue - contextAll.size
        if (room <= 0) return
        val extra = tracks.take(room).map(::item)
        contextAll = contextAll + extra
        context = if (shuffle) (context + extra).shuffled(random) else context + extra
        publish()
    }

    // ---------- Ручная очередь ----------

    /** «В очередь». Если ничего не играет — песня сразу становится текущей. */
    fun add(track: TrackInput, playIfIdle: Boolean = true) {
        val it = item(track)
        when {
            current == null -> setCurrent(it, play = playIfIdle)
            manual.size + context.size >= maxQueue -> return
            else -> manual = manual + it
        }
        publish()
    }

    /** «Играть следующим» — сразу после текущей. */
    fun playNext(track: TrackInput) {
        if (current == null) return add(track)
        if (manual.size + context.size >= maxQueue) return
        manual = listOf(item(track)) + manual
        publish()
    }

    /** Включить одну песню прямо сейчас (например, по ссылке из «Поделиться»). */
    fun playTrackNow(track: TrackInput) = playFrom(listOf(track), 0, null)

    /** Заменить всё списком и начать с первого. */
    fun replaceAll(tracks: List<TrackInput>, name: String? = null) {
        manual = emptyList()
        playFrom(tracks, 0, name)
    }

    // ---------- Управление ----------

    /** positionMs — где сейчас на самом деле играет плеер (одному главный — плеер). */
    fun play(positionMs: Long) {
        if (current == null) return
        this.positionMs = positionMs
        isPlaying = true
        updatedAt = clock()
        publish()
    }

    fun pause(positionMs: Long) {
        if (current == null) return
        this.positionMs = positionMs
        isPlaying = false
        updatedAt = clock()
        publish()
    }

    fun seek(positionMs: Long) {
        val cur = current ?: return
        this.positionMs = positionMs.coerceIn(0, cur.durationMs ?: Long.MAX_VALUE)
        updatedAt = clock()
        publish()
    }

    /**
     * Следующая песня: сначала ручная очередь, потом список; в конце списка — повтор, если включён.
     * @param currentItemId защищает от двойного переключения
     * @param auto песня доиграла сама (тогда «повтор одной» повторяет её)
     */
    fun next(currentItemId: String?, auto: Boolean = false) {
        val cur = current
        if (currentItemId != null && currentItemId != cur?.id) return
        val keepPlaying = isPlaying || auto
        if (auto && repeat == RepeatMode.ONE && cur != null) {
            // новый id — чтобы плеер заново загрузил ту же песню
            setCurrent(copyOf(cur), play = true, rememberPrevious = false)
            publish()
            return
        }
        val nextItem = when {
            manual.isNotEmpty() -> manual.first().also { manual = manual.drop(1) }
            context.isNotEmpty() -> context.first().also { context = context.drop(1) }
            repeat != RepeatMode.OFF && contextAll.isNotEmpty() -> {
                // список закончился — начинаем его заново
                contextAll = contextAll.map(::copyOf)
                val again = if (shuffle) contextAll.shuffled(random) else contextAll
                context = again.drop(1)
                again.first()
            }
            else -> null
        }
        setCurrent(nextItem, play = keepPlaying && nextItem != null)
        publish()
    }

    /** «Назад»: больше 3 с — в начало песни, иначе предыдущая песня. */
    fun previous(positionMs: Long) {
        val cur = current ?: return
        if (positionMs > RESTART_THRESHOLD_MS || played.isEmpty()) {
            seek(0)
            return
        }
        val prev = played.last()
        played = played.dropLast(1)
        // текущая возвращается в начало «далее»: в свой список или в ручную очередь
        if (contextAll.any { it.id == cur.id }) context = listOf(cur) + context else manual = listOf(cur) + manual
        setCurrent(prev, play = true, rememberPrevious = false)
        publish()
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        context = if (shuffle) {
            context.shuffled(random)
        } else {
            // возвращаем исходный порядок: оставшиеся песни списка, идущие после текущей
            val left = context.map { it.id }.toSet()
            contextAll.drop(contextIndex + 1).filter { it.id in left }
        }
        publish()
    }

    fun cycleRepeat() {
        repeat = when (repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        publish()
    }

    // ---------- Правка очереди ----------

    fun remove(itemId: String) {
        manual = manual.filterNot { it.id == itemId }
        context = context.filterNot { it.id == itemId }
        publish()
    }

    /** Переставить внутри своей части очереди (ручная / список); toIndex — позиция внутри этой части. */
    fun move(itemId: String, toIndex: Int) {
        fun List<QueueItem>.moved(): List<QueueItem>? {
            val from = indexOfFirst { it.id == itemId }
            if (from < 0) return null
            val list = toMutableList()
            val x = list.removeAt(from)
            list.add(toIndex.coerceIn(0, list.size), x)
            return list
        }
        val m = manual.moved()
        if (m != null) {
            manual = m
        } else {
            context = context.moved() ?: return
        }
        publish()
    }

    /** Сыграть песню из очереди сейчас. Из списка — песни перед ней пропускаются. */
    fun playNow(itemId: String) {
        val inManual = manual.firstOrNull { it.id == itemId }
        if (inManual != null) {
            manual = manual.filterNot { it.id == itemId }
            setCurrent(inManual, play = true)
        } else {
            val idx = context.indexOfFirst { it.id == itemId }
            if (idx < 0) return
            val target = context[idx]
            context = context.drop(idx + 1)
            setCurrent(target, play = true)
        }
        publish()
    }

    /** Очистить то, что добавили «В очередь» вручную (продолжение списка остаётся). */
    fun clearManual() {
        if (manual.isEmpty()) return
        manual = emptyList()
        publish()
    }

    /** Остановить и очистить всё. */
    fun clear() {
        current = null
        manual = emptyList()
        context = emptyList()
        contextAll = emptyList()
        contextIndex = -1
        contextName = null
        played = emptyList()
        isPlaying = false
        positionMs = 0
        contextId++
        publish()
    }

    companion object {
        /** «Кто добавил» в режиме одному — всегда вы. */
        const val ME = "me"
        const val RESTART_THRESHOLD_MS = 3_000L
        const val MAX_PREVIOUS = 100
    }
}
