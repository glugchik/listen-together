package io.github.glugchik.listentogether.room

/**
 * Замер разницы часов телефона и сервера.
 *
 * Как это работает: телефон отправляет ping со своим временем t0, сервер отвечает своим временем,
 * ответ приходит в момент t1. Время «в пути» RTT = t1 - t0. Считаем, что сервер ответил посередине,
 * в момент (t0 + t1) / 2 по часам телефона. Разница = serverTime - (t0 + t1) / 2.
 * Из нескольких замеров берём тот, где RTT минимальный: он самый точный.
 *
 * Время телефона — монотонное (SystemClock.elapsedRealtime), оно не скачет при смене часов в настройках.
 */
class ClockSync(private val maxSamples: Int = 16) {
    data class Sample(val offsetMs: Long, val rttMs: Long)

    private val samples = ArrayDeque<Sample>()

    /** Добавить замер. Возвращает false, если замер некорректный. */
    @Synchronized
    fun addSample(sentAtLocal: Long, serverTime: Long, receivedAtLocal: Long): Boolean {
        val rtt = receivedAtLocal - sentAtLocal
        if (rtt < 0) return false
        val offset = serverTime - (sentAtLocal + receivedAtLocal) / 2
        samples.addLast(Sample(offset, rtt))
        while (samples.size > maxSamples) samples.removeFirst()
        return true
    }

    @get:Synchronized
    val best: Sample?
        get() = samples.minByOrNull { it.rttMs }

    val isSynced: Boolean get() = best != null

    /** Сколько сейчас на часах сервера. */
    fun serverNow(localNow: Long): Long = localNow + (best?.offsetMs ?: 0)

    @Synchronized
    fun reset() = samples.clear()
}
