package io.github.glugchik.listentogether.player

import io.github.glugchik.listentogether.player.SyncMath.Correction
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.room.RoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMathTest {
    private fun state(positionMs: Long, isPlaying: Boolean, updatedAt: Long, durationMs: Long? = null) = RoomState(
        code = "ABCDEF",
        controlMode = ControlMode.ALL,
        hasPassword = false,
        current = QueueItem("0123456789abcdef", "yt:TESTTRACK00", "t", durationMs = durationMs, addedBy = "x"),
        positionMs = positionMs,
        isPlaying = isPlaying,
        updatedAt = updatedAt,
        serverTime = updatedAt,
        queue = emptyList(),
        members = emptyList(),
    )

    @Test
    fun `во время игры позиция растёт вместе с часами сервера`() {
        assertEquals(12_500L, SyncMath.expectedPosition(state(10_000, true, 1000), 3500))
    }

    @Test
    fun `на паузе позиция стоит`() {
        assertEquals(10_000L, SyncMath.expectedPosition(state(10_000, false, 1000), 99_000))
    }

    @Test
    fun `позиция не выходит за длительность`() {
        assertEquals(5000L, SyncMath.expectedPosition(state(4000, true, 0, durationMs = 5000), 10_000))
    }

    @Test
    fun `большое расхождение — перемотка`() {
        assertEquals(Correction.Seek(10_000), SyncMath.correction(10_400, 10_000, isPlaying = true))
        assertEquals(Correction.Seek(10_000), SyncMath.correction(9_500, 10_000, isPlaying = true))
    }

    @Test
    fun `крошечное расхождение — нормальная скорость`() {
        assertEquals(Correction.Speed(1f), SyncMath.correction(10_035, 10_000, isPlaying = true))
    }

    @Test
    fun `отстаём — чуть быстрее, спешим — чуть медленнее, не больше 3 процентов`() {
        val behind = SyncMath.correction(9_850, 10_000, isPlaying = true) as Correction.Speed
        val ahead = SyncMath.correction(10_150, 10_000, isPlaying = true) as Correction.Speed
        assertTrue(behind.speed > 1f && behind.speed <= 1.03f)
        assertTrue(ahead.speed < 1f && ahead.speed >= 0.97f)
        val small = SyncMath.correction(9_940, 10_000, isPlaying = true) as Correction.Speed
        assertEquals(1.02f, small.speed, 0.001f)
    }

    @Test
    fun `на паузе скорость не трогаем, только перемотка при большом расхождении`() {
        assertEquals(Correction.None, SyncMath.correction(10_100, 10_000, isPlaying = false))
        assertEquals(Correction.Seek(10_000), SyncMath.correction(20_000, 10_000, isPlaying = false))
    }

    @Test
    fun `медиана гасит одиночные выбросы`() {
        val f = SyncMath.DriftFilter(size = 5)
        listOf(50L, 60L, -130L, 55L).forEach { f.add(it) }
        assertTrue(f.isReady)
        assertEquals(55L, f.add(110L))
        f.reset()
        assertEquals(false, f.isReady)
    }

    @Test
    fun `упреждение перемотки учится на промахе и сходится`() {
        val lead = SyncMath.SeekLead()
        var latency = 360L // настоящая задержка перемотки на телефоне
        repeat(6) {
            lead.onSeekWhilePlaying()
            val residual = lead.leadMs - latency // отстаём, если упреждение меньше задержки
            lead.onSettledDrift(residual)
        }
        assertTrue("lead=${lead.leadMs}", kotlin.math.abs(lead.leadMs - latency) < 20)
        // без перемотки результат не учитывается
        val before = lead.leadMs
        lead.onSettledDrift(-500)
        assertEquals(before, lead.leadMs)
        latency = 0
    }

    @Test
    fun `упреждение ограничено`() {
        val lead = SyncMath.SeekLead(maxLeadMs = 1000)
        repeat(10) { lead.onSeekWhilePlaying(); lead.onSettledDrift(-5000) }
        assertEquals(1000L, lead.leadMs)
        lead.onSeekWhilePlaying(); lead.onSettledDrift(5000)
        assertEquals(0L, lead.leadMs)
    }
}
