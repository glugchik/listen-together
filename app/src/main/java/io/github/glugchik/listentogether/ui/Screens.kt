package io.github.glugchik.listentogether.ui

import android.content.Intent
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.glugchik.listentogether.room.MemberView
import io.github.glugchik.listentogether.ui.components.QueueList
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
    var code by rememberSaveable { mutableStateOf(vm.savedCode) }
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

private enum class Tab(val title: String, val icon: Int) {
    ROOM("Комната", R.drawable.ic_home),
    SEARCH("Поиск", R.drawable.ic_search),
    QUEUE("Очередь", R.drawable.ic_queue_music),
}

@Composable
private fun RoomScreen(vm: RoomViewModel, room: RoomState, connection: RoomClient.Connection) {
    val stats by vm.player.stats.collectAsStateWithLifecycle()
    val memberId by vm.client.memberId.collectAsStateWithLifecycle()
    val loadError by vm.player.loadError.collectAsStateWithLifecycle()
    val loading by vm.player.loading.collectAsStateWithLifecycle()
    val artworkUrl by vm.artworkUrl.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Tab.ROOM) }
    // Хост ли я — по данным комнаты (обновляется сразу после передачи роли).
    val isHost = room.members.any { it.id == memberId && it.isHost }
    val canControl = room.controlMode == ControlMode.ALL || isHost
    val track = room.current

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Column {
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
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { tab = t },
                                icon = {
                                    if (t == Tab.QUEUE && room.queue.isNotEmpty()) {
                                        BadgedBox(badge = { Badge { Text("${room.queue.size}") } }) {
                                            Icon(painterResource(t.icon), null)
                                        }
                                    } else {
                                        Icon(painterResource(t.icon), null)
                                    }
                                },
                                label = { Text(t.title) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Column(
                Modifier
                    .padding(padding)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RoomHeader(vm, room, connection)
                when (tab) {
                    Tab.ROOM -> RoomTab(vm, room, memberId, isHost, onOpenSearch = { tab = Tab.SEARCH })
                    Tab.SEARCH -> SearchPanel(vm)
                    Tab.QUEUE -> QueueTab(vm, room, canControl, onOpenSearch = { tab = Tab.SEARCH })
                }
                Spacer(Modifier.height(16.dp))
            }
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

@Composable
private fun RoomHeader(vm: RoomViewModel, room: RoomState, connection: RoomClient.Connection) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Комната", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(room.code, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp)
                if (room.hasPassword) {
                    Icon(painterResource(R.drawable.ic_lock), "С паролем", Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // Поделиться кодом через любой мессенджер (стандартное окно Android, без разрешений).
        IconButton(onClick = {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Заходи слушать музыку вместе! Код комнаты: ${room.code}")
            context.startActivity(Intent.createChooser(send, "Поделиться кодом"))
        }) { Icon(painterResource(R.drawable.ic_share), "Поделиться кодом") }
        IconButton(onClick = vm::leave) { Icon(painterResource(R.drawable.ic_logout), "Выйти из комнаты") }
    }
    if (connection == RoomClient.Connection.RECONNECTING) {
        Text("Связь потеряна, переподключаемся…", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun RoomTab(vm: RoomViewModel, room: RoomState, memberId: String?, isHost: Boolean, onOpenSearch: () -> Unit) {
    var confirm by remember { mutableStateOf<Pair<String, MemberView>?>(null) }

    if (room.current == null) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Пока тихо", style = MaterialTheme.typography.titleMedium)
                Text("Найдите песню — она заиграет у всех в комнате", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenSearch) { Text("Найти музыку") }
                    if (RoomViewModel.canEditServer) OutlinedButton(onClick = vm::addTestTrack) { Text("Метроном") }
                }
            }
        }
    }

    // Режим управления
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Кто управляет плеером", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (room.controlMode == ControlMode.ALL) "Все участники" else "Только хост",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isHost) {
                Switch(checked = room.controlMode == ControlMode.HOST, onCheckedChange = { vm.toggleControlMode() })
            }
        }
    }

    Text("Участники · ${room.members.size}", style = MaterialTheme.typography.titleMedium)
    room.members.forEach { m ->
        MemberRow(
            member = m,
            isMe = m.id == memberId,
            showActions = isHost && m.id != memberId,
            onMakeHost = { confirm = "host" to m },
            onKick = { vm.kick(m.id) },
            onBan = { confirm = "ban" to m },
        )
    }

    confirm?.let { (action, m) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (action == "ban") "Заблокировать ${m.nick}?" else "Сделать ${m.nick} хостом?") },
            text = {
                Text(
                    if (action == "ban") {
                        "Участник будет удалён из комнаты и не сможет вернуться с этого же интернет-адреса."
                    } else {
                        "Вы перестанете быть хостом: управлять участниками и режимом будет ${m.nick}."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (action == "ban") vm.ban(m.id) else vm.makeHost(m.id)
                    confirm = null
                }) { Text(if (action == "ban") "Заблокировать" else "Передать") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun MemberRow(
    member: MemberView,
    isMe: Boolean,
    showActions: Boolean,
    onMakeHost: () -> Unit,
    onKick: () -> Unit,
    onBan: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(40.dp)
                .background(if (member.isHost) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // Ники — только обычный текст.
            Text(
                member.nick.take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                color = if (member.isHost) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(member.nick + if (isMe) " (вы)" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (member.isHost) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_star), null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(" хост", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (showActions) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "Действия с участником") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Сделать хостом") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_star), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; onMakeHost() },
                    )
                    DropdownMenuItem(
                        text = { Text("Удалить из комнаты") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_person_remove), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; onKick() },
                    )
                    DropdownMenuItem(
                        text = { Text("Заблокировать") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_block), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; onBan() },
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueTab(vm: RoomViewModel, room: RoomState, canControl: Boolean, onOpenSearch: () -> Unit) {
    val nickOf: (String) -> String = { id -> room.members.firstOrNull { it.id == id }?.nick ?: "кто-то ушедший" }
    room.current?.let { cur ->
        Text("Сейчас играет", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(vm.artworkFor(cur.trackId), vm.imageLoader, size = 56.dp, corner = 12.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(cur.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                Text(
                    listOfNotNull(cur.artist, "добавил(а) ${nickOf(cur.addedBy)}").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Далее · ${room.queue.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (canControl && room.queue.size > 1) {
            Text("удерживайте трек, чтобы перетащить", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (room.queue.isEmpty()) {
        Text("Очередь пуста", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onOpenSearch) { Text("Добавить музыку") }
    } else {
        QueueList(
            queue = room.queue,
            addedByName = { nickOf(it.addedBy) },
            artworkFor = { vm.artworkFor(it.trackId) },
            loader = vm.imageLoader,
            canEdit = canControl,
            onMove = vm::moveInQueue,
            onRemove = vm::removeFromQueue,
            onPlayNow = vm::playNow,
        )
    }
    if (!canControl) {
        Text("Менять очередь может только хост", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
