package io.github.glugchik.listentogether.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun `команды кодируются так, как ждёт сервер`() {
        assertEquals("""{"type":"create","nick":"Аня"}""", encodeClientMessage(ClientMessage.Create("Аня")))
        assertEquals("""{"type":"leave"}""", encodeClientMessage(ClientMessage.Leave))
        assertEquals("""{"type":"play"}""", encodeClientMessage(ClientMessage.Play()))
        assertEquals("""{"type":"seek","positionMs":1000}""", encodeClientMessage(ClientMessage.Seek(1000)))
        assertEquals(
            """{"type":"set_control_mode","hostToken":"t","mode":"host"}""",
            encodeClientMessage(ClientMessage.SetControlMode("t", ControlMode.HOST)),
        )
        assertEquals(
            """{"type":"queue_add","track":{"trackId":"yt:TESTTRACK00","title":"x","durationMs":5}}""",
            encodeClientMessage(ClientMessage.QueueAdd(TrackInput("yt:TESTTRACK00", "x", durationMs = 5))),
        )
    }

    @Test
    fun `состояние комнаты разбирается`() {
        val json = """
            {"type":"welcome","memberId":"0123456789abcdef","hostToken":"tok","state":{
              "code":"ABCDEF","controlMode":"all","hasPassword":false,
              "current":{"id":"1111111111111111","trackId":"yt:TESTTRACK00","title":"T","durationMs":180000,"addedBy":"0123456789abcdef"},
              "positionMs":500,"isPlaying":true,"updatedAt":100,"serverTime":100,
              "queue":[],"members":[{"id":"0123456789abcdef","nick":"Аня","isHost":true}]}}
        """.trimIndent()
        val msg = parseServerMessage(json) as ServerMessage.Welcome
        assertEquals("tok", msg.hostToken)
        assertEquals("ABCDEF", msg.state.code)
        assertEquals(ControlMode.ALL, msg.state.controlMode)
        assertEquals(180_000L, msg.state.current!!.durationMs)
        assertTrue(msg.state.members.single().isHost)
    }

    @Test
    fun `ошибки и простые сообщения`() {
        assertEquals(ServerMessage.Error("not_allowed", "play"), parseServerMessage("""{"type":"error","code":"not_allowed","for":"play"}"""))
        assertEquals(ServerMessage.HostRevoked, parseServerMessage("""{"type":"host_revoked"}"""))
        assertEquals(ServerMessage.Pong(1, 2), parseServerMessage("""{"type":"pong","clientTime":1,"serverTime":2,"extra":true}"""))
    }

    @Test
    fun `мусор и неизвестные типы игнорируются`() {
        assertNull(parseServerMessage("not json"))
        assertNull(parseServerMessage("""{"type":"evil"}"""))
        assertNull(parseServerMessage("""{"type":"pong"}"""))
    }

    @Test
    fun `проверки полей совпадают с серверными`() {
        assertTrue(Validation.isValidCode(Validation.normalizeCode(" abcdef ")))
        assertFalse(Validation.isValidCode("ABCDE0"))
        assertFalse(Validation.isValidCode("ABCDEL"))
        assertTrue(Validation.isValidTrackId("yt:TESTTRACK00"))
        assertTrue(Validation.isValidTrackId("sc:123"))
        assertFalse(Validation.isValidTrackId("https://youtube.com/watch?v=x"))
        assertTrue(Validation.isValidNick("Аня"))
        assertFalse(Validation.isValidNick("x".repeat(25)))
        assertFalse(Validation.isValidNick("a\nb"))
    }
}
