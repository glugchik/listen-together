package io.github.glugchik.listentogether.sources

/**
 * Выбор звуковой дорожки. Отдельно от NewPipe, чтобы проверять тестами.
 *
 * Все телефоны в комнате должны выбрать одну и ту же дорожку: иначе длительность и начало
 * у разных форматов могут отличаться на доли секунды и сбивать такт. Поэтому правило жёсткое
 * и не зависит от порядка, в котором сервис отдал дорожки.
 */
object StreamSelector {
    enum class Format { M4A, WEBMA, OPUS, MP3, OTHER }
    enum class Delivery { PROGRESSIVE, HLS, OTHER }

    /** Качество: высокое (по умолчанию и всегда в комнате) или экономия трафика. */
    enum class Quality(val maxBitrate: Int) {
        HIGH(200_000),
        SAVER(80_000),
    }

    data class Candidate(
        val index: Int,
        val format: Format,
        val delivery: Delivery,
        /** бит/с; 0 или меньше — неизвестно */
        val bitrate: Int,
        /** false — например, дубляж на другом языке. */
        val isOriginalTrack: Boolean,
    )

    /** Неизвестный битрейт считаем обычным для музыки. */
    private const val UNKNOWN_BITRATE = 128_000

    private fun bitrateOf(c: Candidate) = if (c.bitrate > 0) c.bitrate else UNKNOWN_BITRATE

    /**
     * Насколько хорошо звучит формат при том же битрейте.
     * Opus заметно эффективнее: Opus 160 звучит лучше, чем AAC (m4a) 128 и тем более MP3.
     */
    private fun efficiency(f: Format) = when (f) {
        Format.OPUS -> 1.5
        Format.M4A -> 1.25
        Format.WEBMA -> 1.15
        Format.MP3 -> 1.0
        Format.OTHER -> 0.8
    }

    private fun formatRank(f: Format) = when (f) {
        Format.OPUS -> 0
        Format.M4A -> 1
        Format.MP3 -> 2
        Format.WEBMA -> 3
        Format.OTHER -> 4
    }

    /** «Слышимое качество»: битрейт с поправкой на формат. */
    fun score(c: Candidate): Double = bitrateOf(c) * efficiency(c.format)

    fun choose(candidates: List<Candidate>, quality: Quality = Quality.HIGH): Candidate? {
        val usable = candidates.filter { it.delivery != Delivery.OTHER }
        if (usable.isEmpty()) return null
        val originals = usable.filter { it.isOriginalTrack }.ifEmpty { usable }
        return originals.sortedWith(
            compareBy<Candidate>(
                // 1) обычный файл лучше HLS (точнее перемотка — важно для синхронизации)
                { if (it.delivery == Delivery.PROGRESSIVE) 0 else 1 },
                // 2) не выше выбранного качества (если есть из чего выбрать)
                { if (bitrateOf(it) <= quality.maxBitrate) 0 else 1 },
                // 3) лучшее звучание
                { -score(it) },
                // 4) при равенстве — по формату, битрейту и, в последнюю очередь, по номеру
                { formatRank(it.format) },
                { -bitrateOf(it) },
                { it.index },
            ),
        ).first()
    }

    /** Подпись для экрана плеера: «Opus · 160 кбит/с». */
    fun label(c: Candidate): String {
        val name = when (c.format) {
            Format.OPUS -> "Opus"
            Format.M4A -> "AAC"
            Format.MP3 -> "MP3"
            Format.WEBMA -> "Vorbis"
            Format.OTHER -> "Аудио"
        }
        return if (c.bitrate > 0) "$name · ${(c.bitrate + 500) / 1000} кбит/с" else name
    }
}
