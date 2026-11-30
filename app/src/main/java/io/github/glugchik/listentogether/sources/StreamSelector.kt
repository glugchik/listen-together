package io.github.glugchik.listentogether.sources

/**
 * Выбор звуковой дорожки. Отдельно от NewPipe, чтобы проверять тестами.
 *
 * Все телефоны должны выбрать одну и ту же дорожку: иначе длительность и начало
 * у разных форматов могут отличаться на доли секунды и сбивать такт. Поэтому правило жёсткое и одинаковое.
 */
object StreamSelector {
    enum class Format { M4A, WEBMA, OPUS, MP3, OTHER }
    enum class Delivery { PROGRESSIVE, HLS, OTHER }

    data class Candidate(
        val index: Int,
        val format: Format,
        val delivery: Delivery,
        val bitrate: Int,
        /** false — например, дубляж на другом языке. */
        val isOriginalTrack: Boolean,
    )

    /** Битрейт выше этого не нужен: экономим трафик. */
    private const val MAX_BITRATE = 160_000

    fun choose(candidates: List<Candidate>): Candidate? {
        val usable = candidates.filter { it.delivery != Delivery.OTHER }
        if (usable.isEmpty()) return null
        val originals = usable.filter { it.isOriginalTrack }.ifEmpty { usable }
        return originals.sortedWith(
            compareBy<Candidate>(
                // 1) обычный файл лучше HLS (точнее перемотка)
                { if (it.delivery == Delivery.PROGRESSIVE) 0 else 1 },
                // 2) m4a — у YouTube есть всегда, у всех телефонов будет одинаковый
                { formatRank(it.format) },
                // 3) битрейт: максимальный, но не выше лимита
                { if (it.bitrate in 1..MAX_BITRATE) 0 else 1 },
                { -it.bitrate },
                { it.index },
            ),
        ).first()
    }

    private fun formatRank(f: Format) = when (f) {
        Format.M4A -> 0
        Format.MP3 -> 1
        Format.OPUS -> 2
        Format.WEBMA -> 3
        Format.OTHER -> 4
    }
}
