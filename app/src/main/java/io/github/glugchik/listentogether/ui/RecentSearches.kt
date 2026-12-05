package io.github.glugchik.listentogether.ui

/** Недавние поиски: новые сверху, без повторов (регистр не важен), не больше [MAX]. */
object RecentSearches {
    const val MAX = 10
    private const val MAX_LENGTH = 100

    fun add(list: List<String>, query: String): List<String> {
        val q = clean(query) ?: return list
        return (listOf(q) + list.filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
    }

    fun encode(list: List<String>): String = list.joinToString("\n")

    fun decode(raw: String?): List<String> =
        raw.orEmpty().split('\n').mapNotNull(::clean).distinctBy { it.lowercase() }.take(MAX)

    /** Обычный текст в одну строку: без управляющих символов, обрезан по длине. */
    private fun clean(s: String): String? =
        s.filterNot { it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).ifEmpty { null }
}
