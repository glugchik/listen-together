package io.github.glugchik.listentogether.player

import io.github.glugchik.listentogether.room.TrackInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPlaybackTest {
    private var now = 1000L
    private val lp = LocalPlayback({ now })
    private fun t(n: Int) = TrackInput("yt:aaaaaaaaaa$n", "Song $n", durationMs = 100_000)

    @Test
    fun `первый трек сразу играет, остальные встают в очередь`() {
        lp.add(t(1))
        lp.add(t(2))
        val s = lp.state.value!!
        assertEquals("Song 1", s.current?.title)
        assertTrue(s.isPlaying)
        assertEquals(listOf("Song 2"), s.queue.map { it.title })
    }

    @Test
    fun `пауза и продолжение запоминают позицию плеера`() {
        lp.add(t(1))
        now = 5000
        lp.pause(3_500)
        assertFalse(lp.state.value!!.isPlaying)
        assertEquals(3_500, lp.state.value!!.positionMs)
        lp.play(3_500)
        assertTrue(lp.state.value!!.isPlaying)
        assertEquals(5000, lp.state.value!!.updatedAt)
    }

    @Test
    fun `следующий, двойное нажатие не пропускает трек`() {
        lp.add(t(1)); lp.add(t(2)); lp.add(t(3))
        val first = lp.state.value!!.current!!.id
        lp.next(first)
        lp.next(first) // устаревшее нажатие
        assertEquals("Song 2", lp.state.value!!.current?.title)
        lp.next(null); lp.next(null)
        assertNull(lp.state.value) // всё доиграло — плеер закрыт
    }

    @Test
    fun `перестановка, удаление, сыграть сейчас, поставить следующим`() {
        lp.add(t(0)); lp.add(t(1)); lp.add(t(2)); lp.add(t(3))
        val q = lp.state.value!!.queue
        lp.move(q[2].id, 0)
        assertEquals(listOf("Song 3", "Song 1", "Song 2"), lp.state.value!!.queue.map { it.title })
        lp.remove(q[0].id)
        assertEquals(listOf("Song 3", "Song 2"), lp.state.value!!.queue.map { it.title })
        lp.playNow(q[1].id)
        assertEquals("Song 2", lp.state.value!!.current?.title)
        lp.playNext(t(9))
        assertEquals("Song 9", lp.state.value!!.queue.first().title)
    }

    @Test
    fun `перемотка в пределах трека, очистка`() {
        lp.add(t(1))
        lp.seek(500_000)
        assertEquals(100_000, lp.state.value!!.positionMs)
        lp.clear()
        assertNull(lp.state.value)
    }

    // ---------- Как у стримингов: список, ручная очередь, назад, перемешивание, повтор ----------

    private fun titles() = lp.state.value!!.queue.map { it.title }

    @Test
    fun `нажали песню в списке - дальше идут следующие песни этого списка`() {
        lp.playFrom((1..5).map(::t), 2, "Любимые")
        assertEquals("Song 3", lp.state.value!!.current?.title)
        assertEquals(listOf("Song 4", "Song 5"), titles())
        assertEquals("Любимые", lp.extras.value.contextName)
    }

    @Test
    fun `ручная очередь играет раньше продолжения списка`() {
        lp.playFrom((1..3).map(::t), 0, "Плейлист")
        lp.add(t(9))
        assertEquals(listOf("Song 9", "Song 2", "Song 3"), titles())
        assertEquals(1, lp.extras.value.manualCount)
        lp.next(null)
        assertEquals("Song 9", lp.state.value!!.current?.title)
        lp.next(null)
        assertEquals("Song 2", lp.state.value!!.current?.title)
    }

    @Test
    fun `назад - в начало песни или предыдущая`() {
        lp.playFrom((1..3).map(::t), 0, null)
        lp.next(null) // Song 2
        lp.previous(10_000) // играет уже 10 с — в начало
        assertEquals("Song 2", lp.state.value!!.current?.title)
        assertEquals(0, lp.state.value!!.positionMs)
        lp.previous(1_000) // в первые 3 с — предыдущая
        assertEquals("Song 1", lp.state.value!!.current?.title)
        assertEquals(listOf("Song 2", "Song 3"), titles())
    }

    @Test
    fun `повтор одной песни и всего списка`() {
        lp.playFrom((1..2).map(::t), 0, null)
        lp.cycleRepeat() // ALL
        lp.cycleRepeat() // ONE
        val id = lp.state.value!!.current!!.id
        lp.next(id, auto = true)
        assertEquals("Song 1", lp.state.value!!.current?.title)
        lp.cycleRepeat() // OFF
        lp.cycleRepeat() // ALL
        lp.next(null) // Song 2
        lp.next(null) // список закончился — заново
        assertEquals("Song 1", lp.state.value!!.current?.title)
        assertTrue(lp.state.value!!.isPlaying)
    }

    @Test
    fun `перемешивание и возврат порядка`() {
        val shuffled = LocalPlayback({ now }, random = kotlin.random.Random(42))
        shuffled.playFrom((1..8).map(::t), 0, null)
        shuffled.toggleShuffle()
        val mixed = shuffled.state.value!!.queue.map { it.title }
        assertEquals((2..8).map { "Song $it" }.toSet(), mixed.toSet())
        shuffled.toggleShuffle()
        assertEquals((2..8).map { "Song $it" }, shuffled.state.value!!.queue.map { it.title })
    }

    @Test
    fun `дополнение списка не попадает в другой список`() {
        lp.playFrom(listOf(t(1)), 0, "Поиск")
        val id = lp.contextId
        lp.playFrom(listOf(t(5)), 0, "Любимые")
        lp.appendToContext(id, listOf(t(2)))
        assertTrue(titles().isEmpty())
        lp.appendToContext(lp.contextId, listOf(t(6)))
        assertEquals(listOf("Song 6"), titles())
    }

    @Test
    fun `автопродолжение - похожие встают только когда очередь кончилась`() {
        lp.playFrom((1..2).map(::t), 0, "Плейлист")
        assertFalse(lp.needsMore)
        lp.continueWith("Похожие", listOf(t(7))) // ещё есть что играть — не трогаем
        assertEquals(listOf("Song 2"), titles())
        lp.next(null)
        assertTrue(lp.needsMore)
        lp.continueWith("Похожие на: Song 2", listOf(t(7), t(8)))
        assertEquals(listOf("Song 7", "Song 8"), titles())
        assertEquals("Похожие на: Song 2", lp.extras.value.contextName)
        assertEquals("Song 2", lp.state.value!!.current?.title) // текущая продолжает играть
    }

    @Test
    fun `очистить ручную очередь - продолжение списка остаётся`() {
        lp.playFrom(listOf(t(1), t(2), t(3)), 0, "Список")
        lp.add(t(8), playIfIdle = false)
        lp.add(t(9), playIfIdle = false)
        assertEquals(listOf("Song 8", "Song 9", "Song 2", "Song 3"), titles())
        lp.clearManual()
        assertEquals(listOf("Song 2", "Song 3"), titles())
        assertEquals(0, lp.extras.value.manualCount)
    }

    @Test
    fun `уточнить название списка - только для текущего`() {
        lp.playFrom(listOf(t(1)), 0, "daft punk")
        val id = lp.contextId
        lp.renameContext(id, "Daft Punk")
        assertEquals("Daft Punk", lp.extras.value.contextName)
        lp.playFrom(listOf(t(2)), 0, "Другое")
        lp.renameContext(id, "Старое")
        assertEquals("Другое", lp.extras.value.contextName)
    }
}
