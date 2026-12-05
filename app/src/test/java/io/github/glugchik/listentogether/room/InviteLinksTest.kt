package io.github.glugchik.listentogether.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinksTest {
    @Test
    fun `наши ссылки`() {
        assertEquals("ABC234", InviteLinks.parse("https://listen-together-ywnb.onrender.com/join/ABC234"))
        assertEquals("ABC234", InviteLinks.parse("https://listen-together-ywnb.onrender.com/join/abc234/"))
        assertEquals("ABC234", InviteLinks.parse("unison://join/ABC234"))
        assertEquals("ABC234", InviteLinks.parse(InviteLinks.linkFor("ABC234")))
    }

    @Test
    fun `чужие и кривые ссылки не принимаем`() {
        assertNull(InviteLinks.parse("https://evil.example/join/ABC234"))
        assertNull(InviteLinks.parse("https://listen-together-ywnb.onrender.com.evil.example/join/ABC234"))
        assertNull(InviteLinks.parse("http://listen-together-ywnb.onrender.com/join/ABC234"))
        assertNull(InviteLinks.parse("https://listen-together-ywnb.onrender.com:8443/join/ABC234"))
        assertNull(InviteLinks.parse("https://listen-together-ywnb.onrender.com/join/ABC10O"))
        assertNull(InviteLinks.parse("https://listen-together-ywnb.onrender.com/join/ABC2345"))
        assertNull(InviteLinks.parse("https://listen-together-ywnb.onrender.com/other/ABC234"))
        assertNull(InviteLinks.parse("unison://evil/ABC234"))
        assertNull(InviteLinks.parse("javascript:alert(1)"))
        assertNull(InviteLinks.parse(null))
    }
}
