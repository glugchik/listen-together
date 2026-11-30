package io.github.glugchik.listentogether.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ClockSyncTest {
    @Test
    fun `сдвиг считается по середине интервала`() {
        val c = ClockSync()
        // часы сервера впереди на 5000 мс, сеть симметричная, RTT 100 мс
        c.addSample(sentAtLocal = 1000, serverTime = 6050, receivedAtLocal = 1100)
        assertEquals(5000L, c.best!!.offsetMs)
        assertEquals(100L, c.best!!.rttMs)
        assertEquals(15_000L, c.serverNow(10_000))
    }

    @Test
    fun `берётся замер с минимальной задержкой`() {
        val c = ClockSync()
        c.addSample(0, 5300, 400) // RTT 400, неточный
        c.addSample(1000, 6020, 1040) // RTT 40 — лучший
        c.addSample(2000, 7200, 2300)
        assertEquals(40L, c.best!!.rttMs)
        assertEquals(5000L, c.best!!.offsetMs)
    }

    @Test
    fun `некорректный замер отбрасывается`() {
        val c = ClockSync()
        assertFalse(c.addSample(100, 5000, 50))
        assertNull(c.best)
    }

    @Test
    fun `хранится ограниченное число замеров`() {
        val c = ClockSync(maxSamples = 2)
        c.addSample(0, 0, 10) // лучший, но вытеснится
        c.addSample(100, 100, 150)
        c.addSample(200, 200, 260)
        assertEquals(50L, c.best!!.rttMs)
    }
}
