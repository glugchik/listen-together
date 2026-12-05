package io.github.glugchik.listentogether.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSearchesTest {
    @Test
    fun `новые сверху, без повторов, не больше 10`() {
        var list = emptyList<String>()
        list = RecentSearches.add(list, "daft punk")
        list = RecentSearches.add(list, "Пошлая Молли")
        list = RecentSearches.add(list, "  Daft   Punk ")
        assertEquals(listOf("Daft Punk", "Пошлая Молли"), list)
        repeat(20) { list = RecentSearches.add(list, "q$it") }
        assertEquals(10, list.size)
        assertEquals("q19", list.first())
    }

    @Test
    fun `сохранение и загрузка, мусор отбрасывается`() {
        val list = listOf("a", "b c")
        assertEquals(list, RecentSearches.decode(RecentSearches.encode(list)))
        assertEquals(listOf("x"), RecentSearches.decode("x\n\n\u0007\nX"))
        assertEquals(emptyList<String>(), RecentSearches.decode(null))
    }
}
