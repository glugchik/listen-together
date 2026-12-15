package io.github.glugchik.listentogether.room

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Подключение к серверу комнат.
 *
 * - отправляет команды и получает состояние комнаты;
 * - замеряет разницу часов с сервером (ClockSync);
 * - если связь пропала, сам переподключается и возвращается в ту же комнату.
 */
class RoomClient(
    private val hostTokens: HostTokenStore,
    private val allowInsecure: Boolean,
    private val localClock: () -> Long,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    enum class Connection { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

    sealed interface Event {
        data class Error(val code: String, val forType: String?) : Event
        data class Kicked(val banned: Boolean) : Event
        data object HostRevoked : Event
    }

    /** Что нужно, чтобы вернуться в комнату после обрыва связи. */
    private data class Session(val serverUrl: String, val code: String?, val nick: String, val password: String?)

    val clock = ClockSync()

    private val _connection = MutableStateFlow(Connection.DISCONNECTED)
    val connection: StateFlow<Connection> = _connection.asStateFlow()

    private val _room = MutableStateFlow<RoomState?>(null)
    val room: StateFlow<RoomState?> = _room.asStateFlow()

    private val _memberId = MutableStateFlow<String?>(null)
    val memberId: StateFlow<String?> = _memberId.asStateFlow()

    private val _reactions = MutableSharedFlow<ServerMessage.Reaction>(extraBufferCapacity = 32)
    /** Реакции участников комнаты (и свои тоже — сервер присылает всем). */
    val reactions: SharedFlow<ServerMessage.Reaction> = _reactions.asSharedFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var socket: WebSocket? = null
    private var session: Session? = null
    private var syncJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    /** Были ли мы уже в комнате в этой сессии. Если нет — обрыв значит «не удалось подключиться». */
    private var welcomed = false

    /** hostToken текущей комнаты, если мы её хост. */
    fun hostToken(): String? = _room.value?.code?.let(hostTokens::get)

    // ---------- Вход и выход ----------

    fun create(serverUrl: String, nick: String, password: String?) {
        open(Session(checkUrl(serverUrl), code = null, nick = nick.trim(), password = password))
    }

    fun join(serverUrl: String, code: String, nick: String, password: String?) {
        open(Session(checkUrl(serverUrl), Validation.normalizeCode(code), nick.trim(), password))
    }

    fun leave() {
        send(ClientMessage.Leave)
        closeAll()
    }

    /** Отменить подключение, пока оно не завершилось. */
    fun cancel() = closeAll()

    // ---------- Команды плеера ----------

    fun play(positionMs: Long? = null) = send(ClientMessage.Play(positionMs))
    fun pause(positionMs: Long? = null) = send(ClientMessage.Pause(positionMs))
    fun react(key: String) { if (key in Reactions.keys) send(ClientMessage.React(key)) }

    // ---------- «Общий вкус» ----------

    /** Любимые песни участников этой комнаты (кто поделился). Только в памяти, пока вы в комнате. */
    private val _tastes = MutableStateFlow<Map<String, List<TasteTrack>>>(emptyMap())
    val tastes: StateFlow<Map<String, List<TasteTrack>>> = _tastes.asStateFlow()
    /** Кто-то просит поделиться любимыми (id участника). */
    private val _tasteAsks = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val tasteAsks: SharedFlow<String> = _tasteAsks.asSharedFlow()

    fun shareTaste(tracks: List<TasteTrack>) {
        val clean = Taste.clean(tracks)
        if (clean.isNotEmpty()) send(ClientMessage.ShareTaste(clean))
    }

    fun askTaste() = send(ClientMessage.AskTaste)
    fun seek(positionMs: Long) = send(ClientMessage.Seek(positionMs.coerceAtLeast(0)))
    fun next(currentItemId: String?) = send(ClientMessage.Next(currentItemId))
    fun queueAdd(track: TrackInput) = send(ClientMessage.QueueAdd(track))

    fun queueRemove(itemId: String) = send(ClientMessage.QueueRemove(itemId))
    fun queueMove(itemId: String, toIndex: Int) = send(ClientMessage.QueueMove(itemId, toIndex.coerceAtLeast(0)))

    // ---------- Только для хоста (нужен hostToken) ----------

    fun kick(memberId: String) { hostToken()?.let { send(ClientMessage.Kick(it, memberId)) } }
    fun ban(memberId: String) { hostToken()?.let { send(ClientMessage.Ban(it, memberId)) } }
    fun transferHost(memberId: String) { hostToken()?.let { send(ClientMessage.TransferHost(it, memberId)) } }

    fun setControlMode(mode: ControlMode) {
        hostToken()?.let { send(ClientMessage.SetControlMode(it, mode)) }
    }

    fun dispose() {
        closeAll()
        scope.cancel()
    }

    // ---------- Внутреннее ----------

    /** В release разрешён только wss:// (шифрование). ws:// — только в debug-сборке. */
    private fun checkUrl(url: String): String {
        val u = url.trim()
        val ok = u.startsWith("wss://") || (allowInsecure && u.startsWith("ws://"))
        require(ok) { "Адрес сервера должен начинаться с wss://" }
        return u
    }

    private fun open(s: Session) {
        closeAll()
        session = s
        reconnectAttempt = 0
        welcomed = false
        connect(Connection.CONNECTING)
    }

    private fun connect(state: Connection) {
        val s = session ?: return
        _connection.value = state
        val request = Request.Builder().url(s.serverUrl).build()
        socket = http.newWebSocket(request, Listener())
    }

    private fun send(msg: ClientMessage) {
        socket?.send(encodeClientMessage(msg))
    }

    private fun closeAll() {
        session = null
        reconnectJob?.cancel()
        syncJob?.cancel()
        socket?.close(1000, null)
        socket = null
        clock.reset()
        _room.value = null
        _tastes.value = emptyMap()
        _memberId.value = null
        _connection.value = Connection.DISCONNECTED
    }

    /** Несколько ping сразу после подключения, потом пара раз в 20 секунд. */
    private fun startClockSync(ws: WebSocket) {
        syncJob?.cancel()
        syncJob = scope.launch {
            repeat(8) {
                ws.send(encodeClientMessage(ClientMessage.Ping(localClock())))
                delay(150)
            }
            while (isActive) {
                delay(20_000)
                repeat(3) {
                    ws.send(encodeClientMessage(ClientMessage.Ping(localClock())))
                    delay(200)
                }
            }
        }
    }

    /** Связь оборвалась: если мы уже были в комнате — переподключаемся, иначе сообщаем об ошибке. */
    private fun onDisconnected() {
        if (welcomed) {
            scheduleReconnect()
        } else {
            closeAll()
            _events.tryEmit(Event.Error("connect_failed", null))
        }
    }

    private fun scheduleReconnect() {
        if (session == null || reconnectJob?.isActive == true) return
        syncJob?.cancel()
        _connection.value = Connection.RECONNECTING
        val wait = (1000L shl reconnectAttempt.coerceAtMost(4)).coerceAtMost(15_000)
        reconnectAttempt++
        reconnectJob = scope.launch {
            delay(wait)
            connect(Connection.RECONNECTING)
        }
    }

    private fun handle(ws: WebSocket, msg: ServerMessage) {
        when (msg) {
            is ServerMessage.Welcome -> {
                val s = session ?: return
                msg.hostToken?.let { hostTokens.put(msg.state.code, it) }
                // запомнить код, чтобы после обрыва зайти в ту же комнату
                session = s.copy(code = msg.state.code)
                reconnectAttempt = 0
                welcomed = true
                _memberId.value = msg.memberId
                _room.value = msg.state
                _connection.value = Connection.CONNECTED
            }
            is ServerMessage.State -> _room.value = msg.state
            is ServerMessage.Pong -> clock.addSample(msg.clientTime, msg.serverTime, localClock())
            is ServerMessage.HostToken -> _room.value?.code?.let { hostTokens.put(it, msg.hostToken) }
            ServerMessage.HostRevoked -> {
                _room.value?.code?.let(hostTokens::remove)
                _events.tryEmit(Event.HostRevoked)
            }
            ServerMessage.Left -> Unit
            // Незнакомую реакцию (из будущей версии) просто не показываем.
            is ServerMessage.Reaction -> if (msg.emoji in Reactions.keys) _reactions.tryEmit(msg)
            // Чужие данные ещё раз проверяем и чистим; ушедших участников забываем.
            is ServerMessage.Taste -> {
                val members = _room.value?.members?.map { it.id }?.toSet().orEmpty()
                val clean = Taste.clean(msg.tracks)
                if (msg.memberId in members && clean.isNotEmpty()) {
                    _tastes.value = (_tastes.value + (msg.memberId to clean)).filterKeys { it in members }
                }
            }
            is ServerMessage.TasteAsk -> if (msg.memberId != _memberId.value) _tasteAsks.tryEmit(msg.memberId)
            is ServerMessage.Kicked -> {
                val banned = msg.reason == "banned"
                closeAll()
                _events.tryEmit(Event.Kicked(banned))
            }
            is ServerMessage.Error -> {
                // Не удалось войти — переподключаться бессмысленно.
                if (msg.forType == "join" || msg.forType == "create") {
                    if (msg.code == "room_not_found") session?.code?.let(hostTokens::remove)
                    closeAll()
                }
                _events.tryEmit(Event.Error(msg.code, msg.forType))
            }
        }
        if (ws !== socket) ws.close(1000, null)
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val s = session ?: return
            val hello = if (s.code == null) {
                ClientMessage.Create(s.nick, s.password)
            } else {
                ClientMessage.Join(s.code, s.nick, s.password, hostTokens.get(s.code))
            }
            webSocket.send(encodeClientMessage(hello))
            startClockSync(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket) return
            parseServerMessage(text)?.let { handle(webSocket, it) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket === socket) onDisconnected()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket === socket) onDisconnected()
        }
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
