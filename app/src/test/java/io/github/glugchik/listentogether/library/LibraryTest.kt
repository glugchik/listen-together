package io.github.glugchik.listentogether.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private val a = SavedTrack("yt:aaaaaaaaaaa", "A")
    private val b = SavedTrack("yt:bbbbbbbbbbb", "B")
    private val sc = SavedTrack("sc:12345", "SC")

    @Test
    fun favoritesToggle() {
        var saved = 0
        val lib = Library(persist = { saved++ })
        assertTrue(lib.toggleFavorite(a))
        assertTrue(lib.isFavorite(a.trackId))
        assertFalse(lib.toggleFavorite(a))
        assertFalse(lib.isFavorite(a.trackId))
        assertEquals(2, saved)
    }

    @Test
    fun historyMovesToTopWithoutDuplicates() {
        val lib = Library()
        lib.addToHistory(a)
        lib.addToHistory(b)
        lib.addToHistory(a)
        assertEquals(listOf("A", "B"), lib.data.value.history.map { it.title })
    }

    @Test
    fun historyIsLimited() {
        val lib = Library()
        repeat(Library.MAX_HISTORY + 20) { lib.addToHistory(SavedTrack("sc:$it", "t$it")) }
        assertEquals(Library.MAX_HISTORY, lib.data.value.history.size)
        assertEquals("t${Library.MAX_HISTORY + 19}", lib.data.value.history.first().title)
    }

    @Test
    fun rejectsBadTrackIdsAndForeignArtwork() {
        val lib = Library()
        lib.addToHistory(SavedTrack("https://evil.example/x", "bad"))
        assertTrue(lib.data.value.history.isEmpty())
        lib.addToHistory(sc.copy(artworkUrl = "https://evil.example/a.jpg"))
        assertNull(lib.data.value.history.single().artworkUrl)
    }

    @Test
    fun playlists() {
        val lib = Library()
        val id = lib.createPlaylist("  Дорога  ", a)
        assertNotNull(id)
        val p = lib.data.value.playlists.single()
        assertEquals("Дорога", p.name)
        assertTrue(lib.addToPlaylist(id!!, b))
        assertFalse(lib.addToPlaylist(id, b)) // уже есть
        lib.moveInPlaylist(id, b.trackId, 0)
        assertEquals(listOf("B", "A"), lib.data.value.playlists.single().tracks.map { it.title })
        lib.removeFromPlaylist(id, a.trackId)
        assertEquals(listOf("B"), lib.data.value.playlists.single().tracks.map { it.title })
        lib.renamePlaylist(id, "Утро")
        assertEquals("Утро", lib.data.value.playlists.single().name)
        assertNull(lib.createPlaylist("   "))
        lib.deletePlaylist(id)
        assertTrue(lib.data.value.playlists.isEmpty())
    }

    @Test
    fun remembersSoundCloudArtwork() {
        val lib = Library()
        lib.addToHistory(sc)
        lib.toggleFavorite(sc)
        val url = "https://i1.sndcdn.com/artworks-x-t500x500.jpg"
        lib.rememberArtwork(sc.trackId, url)
        assertEquals(url, lib.artworkFor(sc.trackId))
        assertEquals(url, lib.data.value.favorites.single().artworkUrl)
        // чужой адрес не запоминаем
        lib.rememberArtwork("sc:999", "https://evil.example/a.jpg")
        assertNull(lib.artworkFor("sc:999"))
    }

    @Test
    fun sanitizeDropsGarbage() {
        val d = LibraryData(
            favorites = listOf(a, a, SavedTrack("nope", "x")),
            playlists = listOf(Playlist("p1", "", listOf(a)), Playlist("p2", "ok", listOf(b, b))),
        )
        val s = Library.sanitize(d)
        assertEquals(1, s.favorites.size)
        assertEquals(listOf("ok"), s.playlists.map { it.name })
        assertEquals(1, s.playlists.single().tracks.size)
    }

    @Test
    fun followArtists() {
        val lib = Library()
        val a = io.github.glugchik.listentogether.sources.ArtistRef(
            io.github.glugchik.listentogether.sources.MusicService.YOUTUBE, "https://music.youtube.com/channel/UC123", "Daft Punk",
            avatarUrl = "https://evil.example/a.jpg",
        )
        assertTrue(lib.toggleFollow(a))
        assertTrue(lib.isFollowing(a.url))
        assertNull(lib.data.value.artists.single().avatarUrl) // чужая картинка не сохраняется
        assertFalse(lib.toggleFollow(a))
        // чужой сайт не принимаем
        assertFalse(lib.toggleFollow(a.copy(url = "https://evil.example/channel")))
        assertTrue(lib.data.value.artists.isEmpty())
    }
}
