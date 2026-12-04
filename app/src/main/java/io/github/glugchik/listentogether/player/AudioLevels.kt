package io.github.glugchik.listentogether.player

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** Откуда волна берёт данные: настоящий звук плеера или пример для настроек. */
interface WaveSource {
    /** Последние [out].size значений громкости 0..1 (новые — в конце). */
    fun levels(out: FloatArray, nowNs: Long = System.nanoTime())

    /** Форма звука (−1..1) за одно окно; [back] = 0 — самое свежее, 1 — предыдущее и т. д. false — данных нет. */
    fun scope(out: FloatArray, back: Int = 0, nowNs: Long = System.nanoTime()): Boolean
}

/**
 * Громкость и форма звучащей музыки — для волн на экране.
 * Берём звук прямо у нашего плеера, на пути в динамик: без микрофона и без новых разрешений.
 * Наружу ничего не уходит, хранятся только последние секунды чисел.
 */
class AudioLevels : TeeAudioProcessor.AudioBufferSink, WaveSource {
    private var meter: LevelMeter? = null
    private var encoding = C.ENCODING_INVALID
    private var channels = 0
    private var windowFrames = 1
    private var frameInWindow = 0
    private val scratch = FloatArray(SCOPE_POINTS) // форма текущего окна

    // кольцо: когда показать (System.nanoTime), громкость 0..1 и форма окна
    private val times = LongArray(CAPACITY)
    private val values = FloatArray(CAPACITY)
    private val shapes = Array(CAPACITY) { FloatArray(SCOPE_POINTS) }
    private var head = 0 // куда писать следующее
    private var size = 0
    private var lastDue = 0L
    private var windowNs = WINDOW_MS * 1_000_000L
    private val lock = Any()

    /** Вызывается плеером при смене трека, перемотке и т. п. (поток звука). */
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.encoding = encoding
        channels = channelCount.coerceAtLeast(1)
        val frames = sampleRateHz * WINDOW_MS / 1000
        meter = if (frames > 0) LevelMeter(frames) else null
        if (frames > 0) {
            windowFrames = frames
            windowNs = frames * 1_000_000_000L / sampleRateHz
        }
        frameInWindow = 0
        synchronized(lock) { size = 0; lastDue = 0L }
    }

    /** Кусок звука, который плеер вот-вот отправит в динамик (поток звука). */
    override fun handleBuffer(buffer: ByteBuffer) {
        val m = meter ?: return
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val bytes = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return // другие форматы не разбираем — волны просто будут спокойными
        }
        while (b.remaining() >= bytes * channels) {
            var peak = 0f
            var sum = 0f
            repeat(channels) {
                val s = if (bytes == 2) b.short / 32768f else b.float
                sum += s
                peak = maxOf(peak, abs(s))
            }
            // форма: среднее по каналам, прореженное до SCOPE_POINTS точек на окно
            scratch[(frameInWindow * SCOPE_POINTS / windowFrames).coerceAtMost(SCOPE_POINTS - 1)] = sum / channels
            frameInWindow++
            m.add(peak)?.let {
                push(it)
                frameInWindow = 0
            }
        }
    }

    private fun push(v: Float) {
        // Звук попадает сюда чуть раньше, чем доходит до динамика (у него свой запас) — показываем с той же задержкой.
        // Плеер отдаёт звук порциями, поэтому раскладываем значения ровно по времени: одно на каждое окно.
        synchronized(lock) {
            val due = maxOf(System.nanoTime() + OUTPUT_DELAY_NS, lastDue + windowNs)
            lastDue = due
            times[head] = due
            values[head] = v
            scratch.copyInto(shapes[head])
            head = (head + 1) % CAPACITY
            if (size < CAPACITY) size++
        }
    }

    /** Индекс в кольце самого свежего уже прозвучавшего окна, сдвинутый на [back] назад; -1 — нет. */
    private fun dueIndex(back: Int, nowNs: Long): Int {
        var i = 0
        var skip = back
        while (i < size) {
            val idx = (head - 1 - i + CAPACITY) % CAPACITY
            if (times[idx] <= nowNs) {
                if (skip == 0) return idx
                skip--
            }
            i++
        }
        return -1
    }

    override fun levels(out: FloatArray, nowNs: Long) = snapshot(out, nowNs)

    /** Последние [out].size значений, которые уже звучат (новые — в конце). Недостающее — нули. */
    fun snapshot(out: FloatArray, nowNs: Long = System.nanoTime()) {
        out.fill(0f)
        synchronized(lock) {
            // идём от самого нового к старому, пропуская то, что ещё не прозвучало
            var i = 0
            var k = out.lastIndex
            while (i < size && k >= 0) {
                val idx = (head - 1 - i + CAPACITY) % CAPACITY
                if (times[idx] <= nowNs) out[k--] = values[idx]
                i++
            }
        }
    }

    override fun scope(out: FloatArray, back: Int, nowNs: Long): Boolean = synchronized(lock) {
        val idx = dueIndex(back, nowNs)
        if (idx < 0) {
            out.fill(0f)
            false
        } else {
            val src = shapes[idx]
            for (i in out.indices) out[i] = src[i * src.size / out.size]
            true
        }
    }

    companion object {
        /** Одно значение на ~23 мс звука — около 43 «зубцов» волны в секунду. */
        const val WINDOW_MS = 23
        const val SCOPE_POINTS = 160
        private const val CAPACITY = 512
        private const val OUTPUT_DELAY_NS = 250_000_000L
    }
}

/**
 * Считает громкость окна звука: смесь пика (острые зубцы) и среднего (чтобы тихие места не «дёргались»).
 * Отдельно от плеера, чтобы проверять тестами.
 */
class LevelMeter(private val windowFrames: Int) {
    private var count = 0
    private var peak = 0f
    private var sumSq = 0.0

    /** Добавить один кадр (самый громкий канал, 0..1). Вернёт громкость, когда окно заполнится. */
    fun add(sample: Float): Float? {
        val s = sample.coerceIn(0f, 1f)
        if (s > peak) peak = s
        sumSq += s * s
        count++
        if (count < windowFrames.coerceAtLeast(1)) return null
        val rms = sqrt(sumSq / count).toFloat()
        val level = (0.5f * peak + 0.5f * (rms * 1.6f)).coerceIn(0f, 1f)
        count = 0
        peak = 0f
        sumSq = 0.0
        return level
    }
}

/** Пример «музыки» для настроек: бочка, хэт и мелодия — чтобы показать, как выглядит каждая волна. */
class DemoWaveSource : WaveSource {
    private fun levelAt(tSec: Double): Float {
        val beat = (tSec * 2.1) % 1.0 // ~126 ударов в минуту
        val kick = kotlin.math.exp(-beat * 7)
        val hat = 0.25 * kotlin.math.exp(-((tSec * 4.2) % 1.0) * 14)
        val body = 0.35 + 0.12 * kotlin.math.sin(tSec * 1.3) + 0.06 * kotlin.math.sin(tSec * 17.0)
        return (0.55 * kick + hat + body * 0.6).toFloat().coerceIn(0f, 1f)
    }

    override fun levels(out: FloatArray, nowNs: Long) {
        val now = nowNs / 1e9
        for (i in out.indices) out[i] = levelAt(now - (out.lastIndex - i) * AudioLevels.WINDOW_MS / 1000.0)
    }

    override fun scope(out: FloatArray, back: Int, nowNs: Long): Boolean {
        val t0 = nowNs / 1e9 - back * AudioLevels.WINDOW_MS / 1000.0
        val amp = levelAt(t0)
        val f = 1.0 + 0.4 * kotlin.math.sin(t0 * 0.7)
        for (i in out.indices) {
            val x = i.toDouble() / out.size * 2 * Math.PI
            out[i] = (amp * (0.6 * kotlin.math.sin(x * 2 * f + t0 * 9) + 0.3 * kotlin.math.sin(x * 7 * f - t0 * 13) + 0.12 * kotlin.math.sin(x * 23 + t0 * 31))).toFloat()
        }
        return true
    }
}
