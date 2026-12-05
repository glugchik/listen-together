package io.github.glugchik.listentogether.sources

import java.util.Locale

/**
 * Общий поиск: результаты YouTube Music и SoundCloud вперемешку (YouTube первым — там чаще официальные версии),
 * одна и та же песня из двух мест показывается один раз.
 */
object SearchMerge {
    fun songs(youtube: List<SearchResult>, soundcloud: List<SearchResult>, limit: Int = 40): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val seen = HashSet<String>()
        val n = maxOf(youtube.size, soundcloud.size)
        for (i in 0 until n) {
            for (r in listOfNotNull(youtube.getOrNull(i), soundcloud.getOrNull(i))) {
                if (seen.add(key(r)) && out.size < limit) out += r
            }
        }
        return out
    }

    /** Исполнители: сначала официальные страницы YouTube Music, потом подтверждённые на SoundCloud. */
    fun artists(youtube: List<ArtistRef>, soundcloud: List<ArtistRef>, limit: Int = 6): List<ArtistRef> {
        val out = ArrayList<ArtistRef>()
        val seen = HashSet<String>()
        // по очереди, чтобы были видны оба источника
        val n = maxOf(youtube.size, soundcloud.size)
        for (i in 0 until n) {
            for (a in listOfNotNull(youtube.getOrNull(i), soundcloud.getOrNull(i))) {
                if (out.size < limit && seen.add(a.service.name + ":" + norm(a.name))) out += a
            }
        }
        return out
    }

    /** «Даже моя бейби не знает» от «Пошлая Молли» на YT и SC — одна песня. */
    internal fun key(r: SearchResult): String {
        val artist = norm(mainArtist(r.artist) ?: "")
        val title = norm(LyricsQuery.cleanTitle(r.title, r.artist))
        return "$artist|$title"
    }

    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
}
