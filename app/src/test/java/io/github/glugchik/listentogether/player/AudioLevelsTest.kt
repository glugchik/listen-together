package io.github.glugchik.listentogether.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLevelsTest {
    @Test
    fun `тишина - ноль, громко - много`() {
        val m = LevelMeter(4)
        assertNull(m.add(0f)); assertNull(m.add(0f)); assertNull(m.add(0f))
        assertEquals(0f, m.add(0f)!!, 0.0001f)
        repeat(3) { m.add(0.9f) }
        assertTrue(m.add(0.9f)!! > 0.8f)
    }

    @Test
    fun `значение не выходит за 0-1`() {
        val m = LevelMeter(2)
        m.add(5f)
        assertTrue(m.add(-3f)!! in 0f..1f)
    }

    @Test
    fun `снимок отдаёт только то, что уже звучит, новые в конце`() {
        val levels = AudioLevels()
        levels.flush(1000, 1, androidx.media3.common.C.ENCODING_PCM_FLOAT)
        // 23 кадра = одно окно; громкость 0.5
        val buf = java.nio.ByteBuffer.allocate(23 * 4 * 3).order(java.nio.ByteOrder.nativeOrder())
        repeat(23 * 3) { buf.putFloat(0.5f) }
        buf.flip()
        levels.handleBuffer(buf)
        val out = FloatArray(5)
        levels.snapshot(out, nowNs = System.nanoTime()) // ещё не прозвучало (задержка динамика)
        assertTrue(out.all { it == 0f })
        levels.snapshot(out, nowNs = System.nanoTime() + 1_000_000_000L)
        assertEquals(listOf(0f, 0f), out.take(2))
        assertTrue(out.drop(2).all { it > 0.5f })
        assertEquals(0, buf.position()) // буфер плеера не трогаем
    }
}

class WaveEdgeTest {
    @Test
    fun `край волны никогда не NaN`() {
        for (n in 2..200) for (i in 0 until n) {
            val e = io.github.glugchik.listentogether.ui.components.edge(i, n)
            assertTrue("n=$n i=$i", !e.isNaN() && e in 0f..1f)
        }
    }

    @Test
    fun `пример для настроек даёт данные`() {
        val demo = DemoWaveSource()
        val lv = FloatArray(32); demo.levels(lv)
        assertTrue(lv.any { it > 0f } && lv.all { it in 0f..1f })
        val sc = FloatArray(64)
        assertTrue(demo.scope(sc))
        assertTrue(sc.any { it != 0f })
    }
}
