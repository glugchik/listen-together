package io.github.glugchik.listentogether.room

/** Реакции в комнате: по сети ходит только название, эмодзи рисует само приложение. */
object Reactions {
    val all: List<Pair<String, String>> = listOf(
        "fire" to "🔥",
        "heart" to "❤️",
        "laugh" to "😂",
        "clap" to "👏",
        "wow" to "😮",
    )
    val keys: Set<String> = all.map { it.first }.toSet()
    fun emoji(key: String): String? = all.firstOrNull { it.first == key }?.second
}
