package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.MusicService

@Composable
fun App(vm: RoomViewModel) {
    val room by vm.client.room.collectAsStateWithLifecycle()
    val connection by vm.client.connection.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val current = room
            if (current == null) {
                EntryScreen(vm, busy = connection != RoomClient.Connection.DISCONNECTED)
            } else {
                RoomScreen(vm, current, connection)
            }
        }
    }

    message?.let {
        AlertDialog(
            onDismissRequest = vm::dismissMessage,
            confirmButton = { TextButton(onClick = vm::dismissMessage) { Text("OK") } },
            text = { Text(it) },
        )
    }
}

@Composable
private fun EntryScreen(vm: RoomViewModel, busy: Boolean) {
    var server by rememberSaveable { mutableStateOf(vm.savedServer) }
    var nick by rememberSaveable { mutableStateOf(vm.savedNick) }
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Text("Listen Together", style = MaterialTheme.typography.headlineMedium)
    Text("Слушайте музыку вместе с друзьями", style = MaterialTheme.typography.bodyMedium)

    if (RoomViewModel.canEditServer) {
        OutlinedTextField(
            value = server, onValueChange = { server = it.trim() },
            label = { Text("Сервер (только в debug)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        value = nick, onValueChange = { nick = it.take(Validation.MAX_NICK_LENGTH) },
        label = { Text("Ваш ник") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password, onValueChange = { password = it.take(64) },
        label = { Text("Пароль комнаты (необязательно)") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = { vm.create(server, nick, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("Создать комнату")
    }

    HorizontalDivider(Modifier.padding(vertical = 8.dp))

    OutlinedTextField(
        value = code, onValueChange = { code = Validation.normalizeCode(it).take(6) },
        label = { Text("Код комнаты") }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = { vm.join(server, code, nick, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("Войти по коду")
    }
    if (busy) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Подключение…", Modifier.weight(1f))
            TextButton(onClick = vm::cancelConnect) { Text("Отмена") }
        }
    }
}

@Composable
private fun RoomScreen(vm: RoomViewModel, room: RoomState, connection: RoomClient.Connection) {
    val stats by vm.player.stats.collectAsStateWithLifecycle()
    val memberId by vm.client.memberId.collectAsStateWithLifecycle()
    val isHost = vm.isHost()

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Код комнаты", style = MaterialTheme.typography.labelMedium)
            Text(room.code, fontSize = 36.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        TextButton(onClick = vm::leave) { Text("Выйти") }
    }
    if (connection == RoomClient.Connection.RECONNECTING) {
        Text("Связь потеряна, переподключаемся…", color = MaterialTheme.colorScheme.error)
    }

    val loadError by vm.player.loadError.collectAsStateWithLifecycle()
    val loading by vm.player.loading.collectAsStateWithLifecycle()

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val track = room.current
            if (track == null) {
                Text("Ничего не играет. Найдите песню ниже")
                if (RoomViewModel.canEditServer) {
                    OutlinedButton(onClick = vm::addTestTrack) { Text("Тестовый метроном") }
                }
            } else {
                // Названия и ники — только обычный текст: никаких ссылок и разметки.
                Text(track.title, style = MaterialTheme.typography.titleMedium)
                track.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val err = loadError
                if (err != null && err.itemId == track.id) {
                    Text(err.message, color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::retryTrack) { Text("Повторить") }
                        OutlinedButton(onClick = vm::next) { Text("Следующий") }
                    }
                } else if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Загружаем трек…")
                    }
                }
                PositionSlider(stats.positionMs, track.durationMs, vm::seekTo)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.seekBy(-10_000) }) { Text("−10 с") }
                    Button(onClick = vm::togglePlay) { Text(if (room.isPlaying) "Пауза" else "Играть") }
                    OutlinedButton(onClick = { vm.seekBy(10_000) }) { Text("+10 с") }
                }
                OutlinedButton(onClick = vm::next) { Text("Следующий трек") }
            }
        }
    }

    if (room.queue.isNotEmpty()) {
        Text("Очередь (${room.queue.size})", style = MaterialTheme.typography.titleSmall)
        room.queue.forEachIndexed { i, item ->
            Text("${i + 1}. ${item.title}" + (item.artist?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
        }
    }

    SearchPanel(vm)

    Text("Участники (${room.members.size})", style = MaterialTheme.typography.titleSmall)
    room.members.forEach { m ->
        val you = if (m.id == memberId) " (вы)" else ""
        val host = if (m.isHost) " ★ хост" else ""
        Text("${m.nick}$you$host")
    }

    if (isHost) {
        OutlinedButton(onClick = vm::toggleControlMode) {
            Text(if (room.controlMode == ControlMode.ALL) "Управляют все → только я" else "Управляю только я → все")
        }
    } else if (room.controlMode == ControlMode.HOST) {
        Text("Плеером управляет только хост", style = MaterialTheme.typography.bodySmall)
    }

    Spacer(Modifier.height(8.dp))
    SyncDebug(stats)
}

@Composable
private fun SearchPanel(vm: RoomViewModel) {
    val search by vm.search.collectAsStateWithLifecycle()
    Text("Найти музыку", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicService.entries.forEach { svc ->
            FilterChip(
                selected = search.service == svc,
                onClick = { vm.setSearchService(svc) },
                label = { Text(svc.title) },
            )
        }
    }
    OutlinedTextField(
        value = search.query,
        onValueChange = vm::setSearchQuery,
        label = { Text("Название или исполнитель") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { vm.runSearch() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = vm::runSearch, enabled = !search.loading && search.query.isNotBlank()) {
        Text(if (search.loading) "Ищем…" else "Искать")
    }
    search.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    search.results.forEach { r ->
        Card(
            onClick = { vm.addResult(r) },
            enabled = search.adding == null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                    val sub = listOfNotNull(r.artist, r.durationMs?.let(::formatTime)).joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (search.adding == r.url) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text("+", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun PositionSlider(positionMs: Long, durationMs: Long?, onSeek: (Long) -> Unit) {
    val duration = durationMs ?: return Text(formatTime(positionMs))
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val value = if (dragging) dragValue else (positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Slider(
        value = value,
        onValueChange = { dragging = true; dragValue = it },
        onValueChangeFinished = { dragging = false; onSeek((dragValue * duration).toLong()) },
    )
    Text("${formatTime((value * duration).toLong())} / ${formatTime(duration)}", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SyncDebug(stats: SyncPlayer.Stats) {
    Text(
        "Синхронизация: расхождение ${stats.driftMs?.let { "$it мс" } ?: "—"}, " +
            "скорость ${"%.3f".format(stats.speed)}, перемоток ${stats.seeks}\n" +
            "Часы: сдвиг ${stats.clockOffsetMs ?: "—"} мс, задержка сети ${stats.rttMs ?: "—"} мс",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
}

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
