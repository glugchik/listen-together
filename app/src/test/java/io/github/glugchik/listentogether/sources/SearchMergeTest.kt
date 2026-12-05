package io.github.glugchik.listentogether.sources

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchMergeTest {
    private fun yt(t: String, a: String) = SearchResult(MusicService.YOUTUBE, "https://music.youtube.com/watch?v=$t", t, a, 1000)
    private fun sc(t: String, a: String) = SearchResult(MusicService.SOUNDCLOUD, "https://soundcloud.com/x/$t", t, a, 1000)

    @Test
    fun `вперемешку, YouTube первым, одинаковые песни один раз`() {
        val merged = SearchMerge.songs(
            listOf(yt("Даже моя бейби не знает", "Пошлая Молли"), yt("Мишка", "Пошлая Молли")),
            listOf(sc("Пошлая Молли - Даже моя бейби не знает", "Пошлая Молли"), sc("Тмстс", "Слава Руденко"), sc("Ханнамонтана", "Пошлая Молли")),
        )
        assertEquals(listOf("Даже моя бейби не знает", "Мишка", "Тмстс", "Ханнамонтана"), merged.map { it.title })
        assertEquals(MusicService.YOUTUBE, merged.first().service)
    }

    @Test
    fun `одно место пустое - показываем другое`() {
        assertEquals(2, SearchMerge.songs(emptyList(), listOf(sc("a", "x"), sc("b", "x"))).size)
    }
}
