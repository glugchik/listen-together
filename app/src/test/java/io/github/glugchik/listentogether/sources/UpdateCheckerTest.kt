package io.github.glugchik.listentogether.sources

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    private val checker = UpdateChecker(OkHttpClient())
    private fun body(tag: String, url: String = "https://github.com/glugchik/listen-together/releases/tag/$tag", pre: Boolean = false) =
        """{"tag_name":"$tag","html_url":"$url","draft":false,"prerelease":$pre,"assets":[]}"""

    @Test
    fun `сравнение версий числами`() {
        assertTrue(UpdateChecker.isNewer("0.2.10", "0.2.9"))
        assertTrue(UpdateChecker.isNewer("1.0.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewer("0.2.4", "0.2.4"))
        assertFalse(UpdateChecker.isNewer("0.2.3", "0.2.4"))
        assertFalse(UpdateChecker.isNewer("abc", "0.2.4"))
    }

    @Test
    fun `новая версия - показываем страницу релиза`() {
        assertEquals(
            UpdateInfo("0.2.5", "https://github.com/glugchik/listen-together/releases/tag/v0.2.5"),
            checker.parse(body("v0.2.5"), "0.2.4"),
        )
    }

    @Test
    fun `та же версия, предварительная или чужая ссылка - ничего не показываем`() {
        assertNull(checker.parse(body("v0.2.4"), "0.2.4"))
        assertNull(checker.parse(body("v0.2.5", pre = true), "0.2.4"))
        assertNull(checker.parse(body("v0.2.5", url = "https://evil.example/download.apk"), "0.2.4"))
        assertNull(checker.parse("не json", "0.2.4"))
    }
}
