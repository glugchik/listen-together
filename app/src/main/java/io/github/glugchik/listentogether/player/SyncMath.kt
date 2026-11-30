package io.github.glugchik.listentogether.player

import io.github.glugchik.listentogether.room.RoomState
import kotlin.math.abs

/**
 * Математика синхронизации без Android — её легко проверять тестами.
 */
object SyncMath {
    /** Расхождение больше этого — перематываем. */
    const val SEEK_THRESHOLD_MS = 300L
    /** Расхождение больше этого — явный скачок (перемотка, смена трека), перематываем сразу без сглаживания. */
    const val JUMP_THRESHOLD_MS = 1000L
    /**
     * Подстройка скоростью с «гистерезисом»: начинаем, только когда расхождение заметное (больше START),
     * и прекращаем, когда оно стало совсем маленьким (меньше STOP). Так плеер не дёргается из-за шума измерений.
     */
    const val START_CORRECT_MS = 80L
    const val STOP_CORRECT_MS = 30L
    /** Максимальное изменение скорости: ±1,5% — на слух не заметно. */
    const val MAX_SPEED_DELTA = 0.015f
    /** За сколько секунд стараемся «догнать» расхождение изменением скорости. */
    const val CATCH_UP_SECONDS = 4f

    /** Где сейчас должен играть трек по общим часам комнаты. */
    fun expectedPosition(state: RoomState, serverNow: Long): Long {
        val raw = if (state.isPlaying) state.positionMs + (serverNow - state.updatedAt) else state.positionMs
        val clamped = raw.coerceAtLeast(0)
        val duration = state.current?.durationMs
        return if (duration != null) clamped.coerceAtMost(duration) else clamped
    }

    /**
     * Сглаживание расхождения: позиция плеера измеряется с «шумом»,
     * поэтому решаем по медиане последних замеров, а не по одному.
     */
    class DriftFilter(private val size: Int = 9) {
        private val window = ArrayDeque<Long>()

        fun add(driftMs: Long): Long {
            window.addLast(driftMs)
            while (window.size > size) window.removeFirst()
            return median()
        }

        fun median(): Long {
            val sorted = window.sorted()
            return if (sorted.isEmpty()) 0 else sorted[sorted.size / 2]
        }

        /** Достаточно ли замеров, чтобы им доверять. */
        val isReady: Boolean get() = window.size >= size / 2 + 1

        fun reset() = window.clear()
    }

    /** Не перематывать чаще: каждая перемотка — короткая пауза в звуке. */
    const val MIN_SEEK_INTERVAL_MS = 5000L

    /**
     * Упреждение при перемотке. Перемотка интернет-потока занимает время (телефон докачивает кусок),
     * и за это время общий такт уходит вперёд. Поэтому прыгаем чуть дальше нужного места.
     * Сколько именно — узнаём по опыту: смотрим, насколько отстали после прошлой перемотки.
     */
    class SeekLead(private val maxLeadMs: Long = 2000) {
        var leadMs: Long = 0
            private set
        private var awaitingResult = false

        /**
         * Перемотка во время игры: потом надо посмотреть, насколько промахнулись.
         * learn = false для перемотки при старте воспроизведения: туда входит ещё и загрузка потока,
         * а не только сама перемотка — по ней учиться нельзя, упреждение раздуется.
         */
        fun onSeekWhilePlaying(learn: Boolean = true) {
            awaitingResult = learn
        }

        /** Первое надёжное расхождение после перемотки (минус — отстаём). */
        fun onSettledDrift(driftMs: Long) {
            if (!awaitingResult) return
            awaitingResult = false
            // Подстраиваем не на всё расхождение сразу, чтобы шум не раскачивал.
            leadMs = (leadMs - driftMs / 2).coerceIn(0, maxLeadMs)
        }
    }

    sealed interface Correction {
        data object None : Correction
        data class Seek(val positionMs: Long) : Correction
        data class Speed(val speed: Float) : Correction
    }

    /**
     * Что сделать с плеером.
     * driftMs = фактическая позиция − ожидаемая (плюс — спешим, минус — отстаём).
     */
    fun correction(actualMs: Long, expectedMs: Long, isPlaying: Boolean, correcting: Boolean = false): Correction {
        val drift = actualMs - expectedMs
        if (!isPlaying) {
            return if (abs(drift) > SEEK_THRESHOLD_MS) Correction.Seek(expectedMs) else Correction.None
        }
        val deadband = if (correcting) STOP_CORRECT_MS else START_CORRECT_MS
        return when {
            abs(drift) > SEEK_THRESHOLD_MS -> Correction.Seek(expectedMs)
            abs(drift) <= deadband -> Correction.Speed(1f)
            else -> {
                // Отстаём на 150 мс → за 4 секунды надо догнать 150 мс → скорость ~1.04, ограничиваем до 1.015.
                val delta = (-drift / 1000f / CATCH_UP_SECONDS).coerceIn(-MAX_SPEED_DELTA, MAX_SPEED_DELTA)
                Correction.Speed(1f + delta)
            }
        }
    }
}
