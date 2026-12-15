package io.github.glugchik.listentogether.room

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator

/**
 * Протокол — такой же, как в server/src/protocol.ts.
 * Поле "type" определяет вид сообщения.
 */
@OptIn(ExperimentalSerializationApi::class)
val ProtocolJson = Json {
    classDiscriminator = "type"
    explicitNulls = false // null-поля не отправляем вовсе
    encodeDefaults = false
    ignoreUnknownKeys = true // новые поля от сервера не ломают старое приложение
}

// ---------- Клиент → сервер ----------

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface ClientMessage {
    @Serializable @SerialName("create")
    data class Create(val nick: String, val password: String? = null) : ClientMessage

    @Serializable @SerialName("join")
    data class Join(
        val code: String,
        val nick: String,
        val password: String? = null,
        val hostToken: String? = null,
    ) : ClientMessage

    @Serializable @SerialName("leave")
    data object Leave : ClientMessage

    @Serializable @SerialName("ping")
    data class Ping(val clientTime: Long) : ClientMessage

    @Serializable @SerialName("play")
    data class Play(val positionMs: Long? = null) : ClientMessage

    @Serializable @SerialName("pause")
    data class Pause(val positionMs: Long? = null) : ClientMessage

    @Serializable @SerialName("seek")
    data class Seek(val positionMs: Long) : ClientMessage

    @Serializable @SerialName("next")
    data class Next(val currentItemId: String? = null) : ClientMessage

    @Serializable @SerialName("queue_add")
    data class QueueAdd(val track: TrackInput) : ClientMessage

    @Serializable @SerialName("queue_remove")
    data class QueueRemove(val itemId: String) : ClientMessage

    @Serializable @SerialName("queue_move")
    data class QueueMove(val itemId: String, val toIndex: Int) : ClientMessage

    @Serializable @SerialName("kick")
    data class Kick(val hostToken: String, val memberId: String) : ClientMessage

    @Serializable @SerialName("ban")
    data class Ban(val hostToken: String, val memberId: String) : ClientMessage

    @Serializable @SerialName("transfer_host")
    data class TransferHost(val hostToken: String, val memberId: String) : ClientMessage

    @Serializable @SerialName("set_control_mode")
    data class SetControlMode(val hostToken: String, val mode: ControlMode) : ClientMessage

    /** Реакция (название из [Reactions.keys], не сам эмодзи). */
    @Serializable @SerialName("react")
    data class React(val emoji: String) : ClientMessage

    /** «Общий вкус»: свои любимые песни (до 12) для комнаты. */
    @Serializable @SerialName("taste")
    data class ShareTaste(val tracks: List<TasteTrack>) : ClientMessage

    /** «Общий вкус»: попросить остальных поделиться любимыми. */
    @Serializable @SerialName("taste_ask")
    data object AskTaste : ClientMessage
}

@Serializable
data class TrackInput(
    val trackId: String,
    val title: String,
    val artist: String? = null,
    val durationMs: Long? = null,
)

@Serializable
enum class ControlMode {
    @SerialName("all") ALL,
    @SerialName("host") HOST,
}

// ---------- Сервер → клиент ----------

@Serializable
data class QueueItem(
    val id: String,
    val trackId: String,
    val title: String,
    val artist: String? = null,
    val durationMs: Long? = null,
    val addedBy: String,
)

@Serializable
data class MemberView(val id: String, val nick: String, val isHost: Boolean)

@Serializable
data class RoomState(
    val code: String,
    val controlMode: ControlMode,
    val hasPassword: Boolean,
    val current: QueueItem? = null,
    val positionMs: Long,
    val isPlaying: Boolean,
    /** Время сервера, когда positionMs было актуально. */
    val updatedAt: Long,
    val serverTime: Long,
    val queue: List<QueueItem>,
    val members: List<MemberView>,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface ServerMessage {
    @Serializable @SerialName("welcome")
    data class Welcome(val memberId: String, val hostToken: String? = null, val state: RoomState) : ServerMessage

    @Serializable @SerialName("state")
    data class State(val state: RoomState) : ServerMessage

    @Serializable @SerialName("pong")
    data class Pong(val clientTime: Long, val serverTime: Long) : ServerMessage

    @Serializable @SerialName("host_token")
    data class HostToken(val hostToken: String) : ServerMessage

    @Serializable @SerialName("host_revoked")
    data object HostRevoked : ServerMessage

    @Serializable @SerialName("left")
    data object Left : ServerMessage

    @Serializable @SerialName("kicked")
    data class Kicked(val reason: String) : ServerMessage

    /** Кто-то в комнате отправил реакцию. */
    @Serializable @SerialName("reaction")
    data class Reaction(val memberId: String, val emoji: String) : ServerMessage

    /** Кто-то поделился любимыми песнями («Общий вкус»). */
    @Serializable @SerialName("taste")
    data class Taste(val memberId: String, val tracks: List<TasteTrack>) : ServerMessage

    /** Кто-то собирает «Общий вкус» и просит поделиться. */
    @Serializable @SerialName("taste_ask")
    data class TasteAsk(val memberId: String) : ServerMessage

    @Serializable @SerialName("error")
    data class Error(val code: String, @SerialName("for") val forType: String? = null) : ServerMessage
}

/** Разбирает сообщение сервера; неизвестное или битое — null (игнорируем). */
fun parseServerMessage(text: String): ServerMessage? =
    runCatching { ProtocolJson.decodeFromString(ServerMessage.serializer(), text) }.getOrNull()

fun encodeClientMessage(msg: ClientMessage): String =
    ProtocolJson.encodeToString(ClientMessage.serializer(), msg)

/** Те же правила, что на сервере: так ошибку видно сразу, без запроса. */
object Validation {
    const val MAX_NICK_LENGTH = 24
    private val ROOM_CODE_RE = Regex("^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$")
    private val TRACK_ID_RE = Regex("^(yt:[A-Za-z0-9_-]{11}|sc:[0-9]{1,20})$")

    fun normalizeCode(input: String): String = input.trim().uppercase()
    fun isValidCode(code: String): Boolean = ROOM_CODE_RE.matches(code)
    fun isValidNick(nick: String): Boolean {
        val n = nick.trim()
        return n.isNotEmpty() && n.length <= MAX_NICK_LENGTH && n.none { it.isISOControl() }
    }
    fun isValidTrackId(id: String): Boolean = TRACK_ID_RE.matches(id)
    fun isValidPassword(pw: String): Boolean = pw.length in 4..64
}
