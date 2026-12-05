package io.github.glugchik.listentogether.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** Вышла новая версия: какая и где её страница на GitHub. */
data class UpdateInfo(val version: String, val pageUrl: String)

/**
 * Проверка обновлений через GitHub Releases API.
 * Только узнаём, что вышла новая версия, и показываем кнопку на страницу релиза.
 * Ничего не скачиваем и не устанавливаем сами (так требуют правила безопасности проекта).
 */
class UpdateChecker(private val http: OkHttpClient) {
    @Serializable
    private data class Release(
        @SerialName("tag_name") val tagName: String = "",
        @SerialName("html_url") val htmlUrl: String = "",
        val draft: Boolean = false,
        val prerelease: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** null — обновления нет (или проверить не удалось: тогда просто попробуем в другой раз). */
    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Unison-Android") // общее имя, без личных данных
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val src = r.body.source()
                src.request(MAX_BODY + 1)
                if (src.buffer.size > MAX_BODY) return@runCatching null
                parse(src.buffer.readUtf8(), currentVersion)
            }
        }.getOrNull()
    }

    internal fun parse(body: String, currentVersion: String): UpdateInfo? {
        val rel = runCatching { json.decodeFromString(Release.serializer(), body) }.getOrNull() ?: return null
        if (rel.draft || rel.prerelease) return null
        val version = rel.tagName.removePrefix("v")
        if (!isNewer(version, currentVersion)) return null
        // Открываем только страницу релиза нашего репозитория — никаких других адресов.
        if (!rel.htmlUrl.startsWith(RELEASES_PAGE_PREFIX) || rel.htmlUrl.length > 200) return null
        return UpdateInfo(version, rel.htmlUrl)
    }

    companion object {
        private const val API_URL = "https://api.github.com/repos/glugchik/listen-together/releases/latest"
        const val RELEASES_PAGE_PREFIX = "https://github.com/glugchik/listen-together/releases/"
        private const val MAX_BODY = 256L * 1024

        /** «0.2.10» новее «0.2.9»? Сравниваем числа, а не текст. Кривая версия — не новее. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 }
            val a = parts(candidate) ?: return false
            val b = parts(current) ?: return false
            for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
            return false
        }
    }
}
