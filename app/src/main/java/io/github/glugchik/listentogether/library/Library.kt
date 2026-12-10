package io.github.glugchik.listentogether.library

import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.room.TrackInput
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.ArtistRef
import io.github.glugchik.listentogether.sources.Artwork
import io.github.glugchik.listentogether.sources.isArtistUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.util.UUID

/** Трек в библиотеке: только то, что нужно, чтобы показать и снова включить его. */
@Serializable
data class SavedTrack(
    val trackId: String,
    val title: String,
    val artist: String? = null,
    val durationMs: Long? = null,
    /** Обложка SoundCloud (у YouTube она строится из trackId). Только с разрешённых адресов. */
    val artworkUrl: String? = null,
) {
    fun toInput() = TrackInput(trackId, title, artist, durationMs)

    companion object {
        fun from(t: TrackInput) = SavedTrack(t.trackId, t.title, t.artist, t.durationMs)
        fun from(q: QueueItem) = SavedTrack(q.trackId, q.title, q.artist, q.durationMs)
    }
}

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<SavedTrack> = emptyList(),
)

/** Всё, что хранится в файле библиотеки. */
@Serializable
data class LibraryData(
    val version: Int = 1,
    val favorites: List<SavedTrack> = emptyList(),
    val history: List<SavedTrack> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    /** Исполнители, на которых вы подписаны. */
    val artists: List<ArtistRef> = emptyList(),
)

/**
 * Библиотека на телефоне: любимые, история, плейлисты.
 *
 * Хранится только на этом телефоне (файл в личной папке приложения), никуда не отправляется.
 * Сама логика — без Android, чтобы её можно было проверить тестами; сохранение — через [persist].
 */
class Library(initial: LibraryData = LibraryData(), private val persist: (LibraryData) -> Unit = {}) {
    private val _data = MutableStateFlow(sanitize(initial))
    val data: StateFlow<LibraryData> = _data.asStateFlow()

    private fun change(block: (LibraryData) -> LibraryData) {
        val old = _data.value
        val new = block(old)
        if (new != old) {
            _data.value = new
            persist(new)
        }
    }

    // ---------- Любимые ----------

    fun isFavorite(trackId: String) = _data.value.favorites.any { it.trackId == trackId }

    /** Добавить в любимые или убрать оттуда. Возвращает true, если теперь трек в любимых. */
    fun toggleFavorite(track: SavedTrack): Boolean {
        val t = clean(track) ?: return false
        var nowFavorite = false
        change { d ->
            if (d.favorites.any { it.trackId == t.trackId }) {
                d.copy(favorites = d.favorites.filterNot { it.trackId == t.trackId })
            } else {
                nowFavorite = true
                d.copy(favorites = (listOf(withKnownArtwork(t, d)) + d.favorites).take(MAX_FAVORITES))
            }
        }
        return nowFavorite
    }

    fun removeFavorite(trackId: String) = change { d -> d.copy(favorites = d.favorites.filterNot { it.trackId == trackId }) }

    // ---------- Исполнители ----------

    fun isFollowing(url: String) = _data.value.artists.any { it.url == url }

    /** Подписаться / отписаться. Возвращает true, если теперь подписаны. */
    fun toggleFollow(artist: ArtistRef): Boolean {
        val a = cleanArtist(artist) ?: return false
        var now = false
        change { d ->
            if (d.artists.any { it.url == a.url }) {
                d.copy(artists = d.artists.filterNot { it.url == a.url })
            } else {
                now = true
                d.copy(artists = (listOf(a) + d.artists).take(MAX_ARTISTS))
            }
        }
        return now
    }

    // ---------- История ----------

    /** Трек начал играть: ставим его первым в истории (без повторов). */
    fun addToHistory(track: SavedTrack) {
        val t = clean(track) ?: return
        change { d ->
            val withArt = withKnownArtwork(t, d)
            d.copy(history = (listOf(withArt) + d.history.filterNot { it.trackId == t.trackId }).take(MAX_HISTORY))
        }
    }

    fun removeFromHistory(trackId: String) = change { d -> d.copy(history = d.history.filterNot { it.trackId == trackId }) }

    fun clearHistory() = change { it.copy(history = emptyList()) }

    // ---------- Плейлисты ----------

    /** Создать плейлист. Возвращает его id (или null, если имя пустое / плейлистов слишком много). */
    fun createPlaylist(name: String, first: SavedTrack? = null): String? {
        val n = cleanName(name) ?: return null
        if (_data.value.playlists.size >= MAX_PLAYLISTS) return null
        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        val tracks = listOfNotNull(first?.let(::clean))
        change { d -> d.copy(playlists = d.playlists + Playlist(id, n, tracks)) }
        return id
    }

    /** Импорт: новый плейлист сразу с песнями (без повторов, не больше лимита). Если имя занято — «Имя (2)». */
    fun importPlaylist(name: String, tracks: List<SavedTrack>): String? {
        val base = cleanName(name) ?: return null
        val names = _data.value.playlists.map { it.name }.toSet()
        val unique = generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base.take(MAX_NAME - 4)} ($it)" }.first { it !in names }
        val id = createPlaylist(unique) ?: return null
        val cleanTracks = tracks.mapNotNull(::clean).distinctBy { it.trackId }.take(MAX_PLAYLIST_TRACKS)
        updatePlaylist(id) { it.copy(tracks = cleanTracks.map { t -> withKnownArtwork(t, _data.value) }) }
        return id
    }

    fun renamePlaylist(id: String, name: String) {
        val n = cleanName(name) ?: return
        updatePlaylist(id) { it.copy(name = n) }
    }

    fun deletePlaylist(id: String) = change { d -> d.copy(playlists = d.playlists.filterNot { it.id == id }) }

    /** Добавить трек в плейлист. Возвращает false, если он там уже есть или плейлист полон. */
    fun addToPlaylist(id: String, track: SavedTrack): Boolean {
        val t = clean(track) ?: return false
        val p = _data.value.playlists.firstOrNull { it.id == id } ?: return false
        if (p.tracks.any { it.trackId == t.trackId } || p.tracks.size >= MAX_PLAYLIST_TRACKS) return false
        updatePlaylist(id) { it.copy(tracks = it.tracks + withKnownArtwork(t, _data.value)) }
        return true
    }

    fun removeFromPlaylist(id: String, trackId: String) = updatePlaylist(id) { p -> p.copy(tracks = p.tracks.filterNot { it.trackId == trackId }) }

    fun moveInPlaylist(id: String, trackId: String, toIndex: Int) = updatePlaylist(id) { p ->
        val from = p.tracks.indexOfFirst { it.trackId == trackId }
        if (from < 0) return@updatePlaylist p
        val list = p.tracks.toMutableList()
        val item = list.removeAt(from)
        list.add(toIndex.coerceIn(0, list.size), item)
        p.copy(tracks = list)
    }

    private fun updatePlaylist(id: String, block: (Playlist) -> Playlist) = change { d ->
        d.copy(playlists = d.playlists.map { if (it.id == id) block(it) else it })
    }

    // ---------- Обложки ----------

    /** Обложка, которую мы уже видели для этого трека (нужна для SoundCloud после перезапуска). */
    fun artworkFor(trackId: String): String? {
        val d = _data.value
        return (d.history.asSequence() + d.favorites.asSequence() + d.playlists.asSequence().flatMap { it.tracks })
            .firstOrNull { it.trackId == trackId && it.artworkUrl != null }?.artworkUrl
    }

    /** Узнали обложку трека — запоминаем её во всех местах библиотеки, где он есть без обложки. */
    fun rememberArtwork(trackId: String, url: String) {
        if (!Artwork.isAllowed(url) || url.length > MAX_URL) return
        // У YouTube обложка и так строится из trackId — не храним лишнего.
        if (Artwork.forTrackId(trackId) != null) return
        val fix: (SavedTrack) -> SavedTrack = { if (it.trackId == trackId && it.artworkUrl == null) it.copy(artworkUrl = url) else it }
        change { d ->
            d.copy(
                favorites = d.favorites.map(fix),
                history = d.history.map(fix),
                playlists = d.playlists.map { p -> p.copy(tracks = p.tracks.map(fix)) },
            )
        }
    }

    private fun withKnownArtwork(t: SavedTrack, d: LibraryData): SavedTrack {
        if (t.artworkUrl != null) return t
        val known = (d.history.asSequence() + d.favorites.asSequence() + d.playlists.asSequence().flatMap { it.tracks })
            .firstOrNull { it.trackId == t.trackId && it.artworkUrl != null }?.artworkUrl
        return if (known != null) t.copy(artworkUrl = known) else t
    }

    companion object {
        const val MAX_FAVORITES = 2000
        const val MAX_HISTORY = 200
        const val MAX_PLAYLISTS = 100
        const val MAX_PLAYLIST_TRACKS = 500
        const val MAX_NAME = 60
        const val MAX_TITLE = 200
        const val MAX_URL = 500
        const val MAX_ARTISTS = 500

        fun cleanArtist(a: ArtistRef): ArtistRef? {
            if (a.url.length > MAX_URL || !isArtistUrl(a.service, a.url)) return null
            val name = a.name.trim().take(MAX_TITLE).ifEmpty { return null }
            return ArtistRef(a.service, a.url, name, a.avatarUrl?.takeIf { it.length <= MAX_URL && Artwork.isAllowed(it) }, a.verified)
        }

        private fun cleanName(name: String): String? = name.trim().take(MAX_NAME).ifEmpty { null }

        /** Проверяем всё, что попадает в библиотеку: неверный trackId или чужой адрес обложки не сохраняем. */
        fun clean(t: SavedTrack): SavedTrack? {
            if (!Validation.isValidTrackId(t.trackId)) return null
            val title = t.title.trim().take(MAX_TITLE).ifEmpty { return null }
            return SavedTrack(
                trackId = t.trackId,
                title = title,
                artist = t.artist?.trim()?.take(MAX_TITLE)?.ifEmpty { null },
                durationMs = t.durationMs?.takeIf { it > 0 },
                artworkUrl = t.artworkUrl?.takeIf { it.length <= MAX_URL && Artwork.isAllowed(it) },
            )
        }

        /** Файл мог быть испорчен — оставляем только корректное и в пределах лимитов. */
        fun sanitize(d: LibraryData): LibraryData = LibraryData(
            favorites = d.favorites.mapNotNull(::clean).distinctBy { it.trackId }.take(MAX_FAVORITES),
            history = d.history.mapNotNull(::clean).distinctBy { it.trackId }.take(MAX_HISTORY),
            playlists = d.playlists
                .mapNotNull { p ->
                    val name = cleanName(p.name) ?: return@mapNotNull null
                    if (p.id.isEmpty() || p.id.length > 40) return@mapNotNull null
                    Playlist(p.id, name, p.tracks.mapNotNull(::clean).distinctBy { it.trackId }.take(MAX_PLAYLIST_TRACKS))
                }
                .distinctBy { it.id }
                .take(MAX_PLAYLISTS),
            artists = d.artists.mapNotNull(::cleanArtist).distinctBy { it.url }.take(MAX_ARTISTS),
        )
    }
}
