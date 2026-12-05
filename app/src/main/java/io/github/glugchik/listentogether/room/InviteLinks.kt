package io.github.glugchik.listentogether.room

import java.net.URI

/**
 * Ссылка-приглашение в комнату: https://<наш сервер>/join/<КОД>.
 * Принимаем только наш адрес (или unison://join/<КОД> со страницы приглашения) и только правильный код.
 */
object InviteLinks {
    /** Сервер комнат — тот же, что в приложении по умолчанию. */
    const val HOST = "listen-together-ywnb.onrender.com"

    fun linkFor(code: String): String = "https://$HOST/join/$code"

    /** Код комнаты из ссылки или null, если ссылка не наша / код неправильный. */
    fun parse(link: String?): String? {
        val uri = runCatching { URI(link?.trim()?.take(200) ?: return null) }.getOrNull() ?: return null
        val raw = when {
            uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(HOST, ignoreCase = true) && uri.port == -1 ->
                Regex("^/join/([A-Za-z0-9]{6})/?$").find(uri.rawPath ?: "")?.groupValues?.get(1)
            uri.scheme.equals("unison", ignoreCase = true) && uri.host.equals("join", ignoreCase = true) ->
                Regex("^/([A-Za-z0-9]{6})/?$").find(uri.rawPath ?: "")?.groupValues?.get(1)
            else -> null
        } ?: return null
        return Validation.normalizeCode(raw).takeIf(Validation::isValidCode)
    }
}
