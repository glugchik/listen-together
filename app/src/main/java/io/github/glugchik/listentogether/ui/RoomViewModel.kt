package io.github.glugchik.listentogether.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.glugchik.listentogether.BuildConfig
import io.github.glugchik.listentogether.player.SyncMath
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.EncryptedHostTokenStore
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.TestTrackSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RoomViewModel(app: Application) : AndroidViewModel(app) {
    private val localClock: () -> Long = SystemClock::elapsedRealtime

    val client = RoomClient(
        hostTokens = EncryptedHostTokenStore(app),
        allowInsecure = BuildConfig.ALLOW_INSECURE_WS,
        localClock = localClock,
    )

    val player = SyncPlayer(
        context = app,
        scope = viewModelScope,
        room = client.room,
        clock = client.clock,
        localClock = localClock,
        source = TestTrackSource,
        onTrackEnded = { itemId -> client.next(itemId) },
    ).also { it.start() }

    /** Сообщение для пользователя (ошибка или событие). */
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    init {
        viewModelScope.launch {
            client.events.collect { e ->
                _message.value = when (e) {
                    is RoomClient.Event.Error -> errorText(e.code)
                    is RoomClient.Event.Kicked -> if (e.banned) "Хост заблокировал вас в этой комнате" else "Хост удалил вас из комнаты"
                    RoomClient.Event.HostRevoked -> "Вы больше не хост этой комнаты"
                }
            }
        }
    }

    fun dismissMessage() { _message.value = null }

    /** Проверяем поля сразу, чтобы не гонять заведомо неверные запросы на сервер. */
    private fun validate(nick: String, password: String, code: String? = null): String? = when {
        !Validation.isValidNick(nick) -> "Ник: от 1 до ${Validation.MAX_NICK_LENGTH} символов"
        password.isNotEmpty() && !Validation.isValidPassword(password) -> "Пароль: от 4 до 64 символов"
        code != null && !Validation.isValidCode(Validation.normalizeCode(code)) -> "Код комнаты — 6 символов"
        else -> null
    }

    fun create(serverUrl: String, nick: String, password: String) {
        validate(nick, password)?.let { _message.value = it; return }
        runCatching { client.create(serverUrl, nick, password.ifEmpty { null }) }
            .onFailure { _message.value = it.message }
    }

    fun join(serverUrl: String, code: String, nick: String, password: String) {
        validate(nick, password, code)?.let { _message.value = it; return }
        runCatching { client.join(serverUrl, code, nick, password.ifEmpty { null }) }
            .onFailure { _message.value = it.message }
    }

    fun leave() = client.leave()

    fun addTestTrack() = client.queueAdd(TestTrackSource.testTrack)

    fun togglePlay() {
        val state = client.room.value ?: return
        val pos = SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
        if (state.isPlaying) client.pause(pos) else client.play(pos)
    }

    fun seekBy(deltaMs: Long) {
        val state = client.room.value ?: return
        val pos = SyncMath.expectedPosition(state, client.clock.serverNow(localClock()))
        client.seek(pos + deltaMs)
    }

    fun seekTo(positionMs: Long) = client.seek(positionMs)

    fun next() = client.next(client.room.value?.current?.id)

    fun isHost(): Boolean = client.hostToken() != null

    fun toggleControlMode() {
        val mode = client.room.value?.controlMode ?: return
        client.setControlMode(if (mode == ControlMode.ALL) ControlMode.HOST else ControlMode.ALL)
    }

    override fun onCleared() {
        player.release()
        client.dispose()
    }

    private fun errorText(code: String) = when (code) {
        "room_not_found" -> "Комната не найдена. Проверьте код"
        "wrong_password" -> "Неверный пароль"
        "banned" -> "Вы заблокированы в этой комнате"
        "room_full" -> "Комната заполнена"
        "rate_limited" -> "Слишком много попыток. Подождите минуту"
        "too_many_rooms", "server_full" -> "Сейчас нельзя создать комнату, попробуйте позже"
        "not_allowed" -> "Хост разрешил управлять только себе"
        "no_track" -> "Сначала добавьте трек"
        "queue_full" -> "Очередь заполнена"
        else -> "Ошибка: $code"
    }

    companion object {
        val defaultServerUrl: String = BuildConfig.DEFAULT_SERVER_URL
        val canEditServer: Boolean = BuildConfig.DEBUG
    }
}
