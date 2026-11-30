package io.github.glugchik.listentogether.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.ControlMode
import io.github.glugchik.listentogether.room.RoomClient
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.room.Validation
import io.github.glugchik.listentogether.sources.MusicService
import io.github.glugchik.listentogether.ui.components.ArtworkImage
import io.github.glugchik.listentogether.ui.components.MiniPlayer
import io.github.glugchik.listentogether.ui.components.NowPlayingScreen
import io.github.glugchik.listentogether.ui.components.formatTime

@Composable
fun App(vm: RoomViewModel) {
    val room by vm.client.room.collectAsStateWithLifecycle()
    val connection by vm.client.connection.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val current = room
        if (current == null) {
            Column(
                Modifier
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EntryScreen(vm, busy = connection != RoomClient.Connection.DISCONNECTED)
            }
        } else {
            RoomScreen(vm, current, connection)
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

// ---------------- Вход ----------------

@Composable
private fun EntryScreen(vm: RoomViewModel, busy: Boolean) {
    var server by rememberSaveable { mutableStateOf(vm.savedServer) }
    var nick by rememberSaveable { mutableStateOf(vm.savedNick) }
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Spacer(Modifier.height(24.dp))
    Box(
        Modifier
            .size(72.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
    Text("Listen Together", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text("Слушайте музыку вместе с друзьями — в одно и то же время", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))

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

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Войти к друзьям", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = code, onValueChange = { code = Validation.normalizeCode(it).take(6) },
                label = { Text("Код комнаты") }, singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { vm.join(server, code, nick, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Войти по коду")
            }
        }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Своя комната", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = password, onValueChange = { password = it.take(64) },
                label = { Text("Пароль комнаты (необязательно)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { vm.create(server, nick, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Создать комнату")
            }
        }
    }

    if (busy) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Подключение…", Modifier.weight(1f))
            TextButton(onClick = vm::cancelConnect) { Text("Отмена") }
        }
    }
}

// ---------------- Комната ----------------

@Composable
private fun RoomScreen(vm: RoomViewModel, room: RoomState, connection: RoomClient.Connection) {
    val stats by vm.player.stats.collectAsStateWithLifecycle()
    val memberId by vm.client.memberId.collectAsStateWithLifecycle()
    val loadError by vm.player.loadError.collectAsStateWithLifecycle()
    val loading by vm.player.loading.collectAsStateWithLifecycle()
    val artworkUrl by vm.artworkUrl.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val isHost = vm.isHost()
    val canControl = room.controlMode == ControlMode.ALL || isHost
    val track = room.current

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Шапка: код комнаты и выход
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Комната", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(room.code, fontSize = 32.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp)
                }
                if (room.hasPassword) Icon(painterResource(R.drawable.ic_lock), "С паролем", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = vm::leave) { Icon(painterResource(R.drawable.ic_logout), "Выйти из комнаты") }
            }
            if (connection == RoomClient.Connection.RECONNECTING) {
                Text("Связь потеряна, переподключаемся…", color = MaterialTheme.colorScheme.error)
            }

            // Участники
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_people), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${room.members.size}", style = MaterialTheme.typography.labelLarge)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                room.members.take(6).forEach { m ->
                    // Ники — только обычный текст.
                    AssistChip(
                        onClick = {},
                        label = { Text(m.nick + if (m.id == memberId) " (вы)" else "", maxLines = 1) },
                        leadingIcon = {
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .background(if (m.isHost) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    m.nick.take(1).uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (m.isHost) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        },
                    )
                }
            }
            if (isHost) {
                TextButton(onClick = vm::toggleControlMode) {
                    Text(if (room.controlMode == ControlMode.ALL) "Сейчас управляют все · сделать «только я»" else "Сейчас управляю только я · разрешить всем")
                }
            } else if (room.controlMode == ControlMode.HOST) {
                Text("Плеером управляет только хост", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (track == null) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Пока тихо", style = MaterialTheme.typography.titleMedium)
                        Text("Найдите песню ниже — она заиграет у всех в комнате", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (RoomViewModel.canEditServer) {
                            OutlinedButton(onClick = vm::addTestTrack) { Text("Тестовый метроном") }
                        }
                    }
                }
            }

            // Очередь
            if (room.queue.isNotEmpty()) {
                Text("Далее в очереди", style = MaterialTheme.typography.titleMedium)
                room.queue.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArtworkImage(vm.artworkFor(item.trackId), vm.imageLoader, size = 44.dp, corner = 10.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 12.dp),
                        ) {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(item.artist, item.durationMs?.let(::formatTime)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SearchPanel(vm)
            // место под мини-плеер
            Spacer(Modifier.height(if (track != null) 110.dp else 24.dp))
        }

        // Мини-плеер внизу
        if (track != null) {
            MiniPlayer(
                track = track,
                artworkUrl = artworkUrl,
                loader = vm.imageLoader,
                isPlaying = room.isPlaying,
                positionMs = stats.positionMs,
                onTogglePlay = vm::togglePlay,
                onNext = vm::next,
                onExpand = { expanded = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // Полный экран «Сейчас играет»
        AnimatedVisibility(
            visible = expanded && track != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            if (track != null) {
                val err = loadError?.takeIf { it.itemId == track.id }?.message
                NowPlayingScreen(
                    roomCode = room.code,
                    track = track,
                    nextUp = room.queue.firstOrNull(),
                    artworkUrl = artworkUrl,
                    loader = vm.imageLoader,
                    isPlaying = room.isPlaying,
                    stats = stats,
                    loading = loading,
                    error = err,
                    canControl = canControl,
                    showDebug = RoomViewModel.canEditServer,
                    onCollapse = { expanded = false },
                    onTogglePlay = vm::togglePlay,
                    onSeekBy = vm::seekBy,
                    onSeekTo = vm::seekTo,
                    onNext = vm::next,
                    onRetry = vm::retryTrack,
                )
            }
        }
    }
}

// ---------------- Поиск ----------------

@Composable
private fun SearchPanel(vm: RoomViewModel) {
    val search by vm.search.collectAsStateWithLifecycle()
    Text("Найти музыку", style = MaterialTheme.typography.titleMedium)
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
        placeholder = { Text("Название или исполнитель") },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
        trailingIcon = {
            if (search.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else if (search.query.isNotEmpty()) IconButton(onClick = { vm.setSearchQuery("") }) { Icon(painterResource(R.drawable.ic_close), "Очистить") }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { vm.runSearch() }),
        modifier = Modifier.fillMaxWidth(),
    )
    search.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    search.results.forEach { r ->
        Surface(
            onClick = { vm.addResult(r) },
            enabled = search.adding == null,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(r.thumbnailUrl, vm.imageLoader, size = 52.dp, corner = 10.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sub = listOfNotNull(r.artist, r.durationMs?.let(::formatTime)).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                if (search.adding == r.url) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(R.drawable.ic_add), "Добавить в очередь", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
