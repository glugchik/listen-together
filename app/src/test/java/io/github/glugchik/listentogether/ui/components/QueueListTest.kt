package io.github.glugchik.listentogether.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueListTest {
    @Test
    fun `перетаскивание - новая позиция по смещению`() {
        val row = 100f
        assertEquals(0, dragTargetIndex(0, 30f, row, 5)) // чуть сдвинули — остаётся
        assertEquals(1, dragTargetIndex(0, 60f, row, 5)) // больше половины строки — на следующее место
        assertEquals(3, dragTargetIndex(1, 210f, row, 5))
        assertEquals(0, dragTargetIndex(3, -1000f, row, 5)) // далеко вверх — в начало
        assertEquals(4, dragTargetIndex(2, 1000f, row, 5)) // далеко вниз — в конец
        assertEquals(-1, dragTargetIndex(-1, 100f, row, 5))
    }
}
