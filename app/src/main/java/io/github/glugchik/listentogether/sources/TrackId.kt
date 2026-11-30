package io.github.glugchik.listentogether.sources

import io.github.glugchik.listentogether.room.Validation

/** Откуда трек. */
enum class MusicService(val prefix: String, val title: String) {
    YOUTUBE("yt", "YouTube Music"),
    SOUNDCLOUD("sc", "SoundCloud"),
}

/**
 * trackId в формате протокола: `yt:<videoId>` или `sc:<числовой id>`.
 * Никаких произвольных ссылок — только эти два вида.
 */
data class TrackId(val service: MusicService, val id: String) {
    override fun toString() = "${service.prefix}:$id"

    companion object {
        fun parse(value: String): TrackId? {
            if (!Validation.isValidTrackId(value)) return null
            val (prefix, id) = value.split(":", limit = 2)
            val service = MusicService.entries.first { it.prefix == prefix }
            return TrackId(service, id)
        }

        private val YT_ID = Regex("^[A-Za-z0-9_-]{11}$")
        private val SC_ID = Regex("^[0-9]{1,20}$")

        fun youtube(videoId: String): TrackId? = if (YT_ID.matches(videoId)) TrackId(MusicService.YOUTUBE, videoId) else null
        fun soundcloud(trackId: String): TrackId? = if (SC_ID.matches(trackId)) TrackId(MusicService.SOUNDCLOUD, trackId) else null
    }
}
