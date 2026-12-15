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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.CompositionLocalProvider
import io.github.glugchik.listentogether.ui.components.LocalNowPlaying
import io.github.glugchik.listentogether.ui.components.NowPlayingInfo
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
import io.github.glugchik.listentogether.library.SavedTrack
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
    val message by vm.message.collectAsStateWithLifecycle()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        MainScreen(vm)
    }

    message?.let {
        AlertDialog(
            onDismissRequest = vm::dismissMessage,
            confirmButton = { TextButton(onClick = vm::dismissMessage) { Text("OK") } },
            text = { Text(it) },
        )
    }
}

// ---------------- Главный экран ----------------

private enum class Tab(val title: String, val icon: Int) {
    HOME("Главная", R.drawable.ic_home),
    SEARCH("Поиск", R.drawable.ic_search),
    LIBRARY("Библиотека", R.drawable.ic_queue_music),
    TOGETHER("Вместе", R.drawable.ic_people),
}

@Composable
private fun MainScreen(vm: RoomViewModel) {
    // Что сейчас играет и как громко — для волн в плеере и у песни в любом списке.
    val active by vm.active.collectAsStateWithLifecycle()
    val nowPlaying = remember(active?.current, active?.isPlaying) {
        NowPlayingInfo(active?.current, active?.isPlaying == true, vm.player.audioLevels)
    }
    CompositionLocalProvider(LocalNowPlaying provides nowPlaying) { MainScreenContent(vm) }
}

@Composable
private fun MainScreenContent(vm: RoomViewModel) {
    val room by vm.client.room.collectAsStateWithLifecycle()
    val state by vm.active.collectAsStateWithLifecycle()
    val connection by vm.client.connection.collectAsStateWithLifecycle()
    val stats by vm.player.stats.collectAsStateWithLifecycle()
    val memberId by vm.client.memberId.collectAsStateWithLifecycle()
    val loadError by vm.player.loadError.collectAsStateWithLifecycle()
    val loading by vm.player.loading.collectAsStateWithLifecycle()
    val artworkUrl by vm.artworkUrl.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val lib by vm.library.collectAsStateWithLifecycle()
    val toast by vm.toastText.collectAsStateWithLifecycle()
    val extras by vm.extras.collectAsStateWithLifecycle()
    val artistUi by vm.artist.collectAsStateWithLifecycle()
    val contentScroll = rememberScrollState()
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    // Открыли ссылку-приглашение — показываем вкладку «Вместе».
    val openTogether by vm.openTogether.collectAsStateWithLifecycle()
    LaunchedEffect(openTogether) {
        if (openTogether > 0) {
            expanded = false; queueOpen = false; lyricsOpen = false
            vm.closeArtist()
            tab = Tab.TOGETHER
        }
    }
    val waveEnabled by vm.waveEnabled.collectAsStateWithLifecycle()
    val waveStyle by vm.waveStyle.collectAsStateWithLifecycle()
    var wavePicker by remember { mutableStateOf(false) }
    val outputs by vm.outputDevices.collectAsStateWithLifecycle()
    val selectedOutput by vm.selectedOutput.collectAsStateWithLifecycle()
    var outputPicker by remember { mutableStateOf(false) }
    var sleepSheet by remember { mutableStateOf(false) }
    var eqSheet by remember { mutableStateOf(false) }
    val soundNow by vm.sound.collectAsStateWithLifecycle()
    val sleepTimer by vm.sleepTimer.collectAsStateWithLifecycle()
    // Открыли/закрыли исполнителя или сменили вкладку — показываем экран с самого верха.
    LaunchedEffect(artistUi?.ref?.name, tab) { contentScroll.scrollTo(0) }
    var addToPlaylist by remember { mutableStateOf<SavedTrack?>(null) }
    var openPlaylist by rememberSaveable { mutableStateOf<String?>(null) }

    val currentRoom = room
    // Хост ли я — по данным комнаты (обновляется сразу после передачи роли).
    val isHost = currentRoom?.members?.any { it.id == memberId && it.isHost } == true
    // Одному — управляю всем; в комнате — по режиму управления.
    val canControl = currentRoom == null || currentRoom.controlMode == ControlMode.ALL || isHost
    val track = state?.current
    val queueSize = state?.queue?.size ?: 0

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
                            isPlaying = state?.isPlaying == true,
                            positionMs = stats.positionMs,
                            onTogglePlay = vm::togglePlay,
                            onNext = vm::next,
                            onExpand = { expanded = true },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            onPrevious = vm::previousTrack,
                        )
                    }
                    FloatingNavBar(
                        selected = tab,
                        inRoom = currentRoom != null,
                        queueSize = queueSize,
                        onSelect = {
                            if (it == Tab.LIBRARY && tab == Tab.LIBRARY) openPlaylist = null
                            vm.closeArtist()
                            tab = it
                        },
                    )
                }
            },
        ) { padding ->
            Column(
                Modifier
                    .padding(padding)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp)
                    .verticalScroll(contentScroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (artistUi != null) {
                    ArtistScreen(vm)
                } else when (tab) {
                    Tab.HOME -> HomeScreen(
                        vm,
                        room = currentRoom,
                        onOpenSearch = { tab = Tab.SEARCH },
                        onOpenTogether = { tab = Tab.TOGETHER },
                        onOpenLibrary = { openPlaylist = null; tab = Tab.LIBRARY },
                        onOpenPlaylist = { openPlaylist = it; tab = Tab.LIBRARY },
                        onOpenSettings = { settingsOpen = true },
                        onOpenStats = { statsOpen = true },
                        onOpenLibrarySection = { i -> openPlaylist = null; vm.setLibrarySection(i); tab = Tab.LIBRARY },
                    )
                    Tab.TOGETHER ->
                        if (currentRoom != null) {
                            RoomHeader(vm, currentRoom, connection)
                            RoomTab(vm, currentRoom, memberId, isHost, onOpenSearch = { tab = Tab.SEARCH }, onOpenQueue = { queueOpen = true })
                        } else {
                            TogetherStart(vm, busy = connection != RoomClient.Connection.DISCONNECTED)
                        }
                    Tab.SEARCH -> {
                        Spacer(Modifier.height(8.dp))
                        SearchPanel(vm)
                    }
                    Tab.LIBRARY -> {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Библиотека", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { settingsOpen = true }) { Icon(painterResource(R.drawable.ic_settings), "Настройки") }
                        }

                        LibraryTab(vm, openPlaylist, onOpenPlaylist = { openPlaylist = it })
                    }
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
                val err = loadError?.takeIf { it.itemId == track.id }?.let {
                    if (it.network) "Нет интернета — продолжим сами, когда связь вернётся" else it.message
                }
                NowPlayingScreen(
                    roomCode = currentRoom?.code,
                    track = track,
                    nextUp = state?.queue?.firstOrNull(),
                    artworkUrl = artworkUrl,
                    loader = vm.imageLoader,
                    isPlaying = state?.isPlaying == true,
                    stats = stats,
                    loading = loading,
                    error = err,
                    canControl = canControl,
                    isFavorite = lib.favorites.any { it.trackId == track.trackId },
                    onToggleFavorite = { vm.toggleFavorite(SavedTrack.from(track)) },
                    onAddToPlaylist = { addToPlaylist = SavedTrack.from(track) },
                    onOpenTogether = { expanded = false; tab = Tab.TOGETHER },
                    onOpenLyrics = { lyricsOpen = true },
                    onOpenQueue = { queueOpen = true },
                    qualityLabel = if (loading) null else vm.qualityLabel(track.trackId),
                    onOpenArtist = if (track.artist != null) {
                        { expanded = false; vm.openArtistOf(track.trackId, track.artist) }
                    } else null,
                    extras = if (currentRoom == null) extras else null,
                    onPrevious = vm::previous,
                    onShuffle = vm::toggleShuffle,
                    onRepeat = vm::cycleRepeat,
                    showDebug = RoomViewModel.canEditServer && currentRoom != null,
                    onCollapse = { expanded = false },
                    onTogglePlay = vm::togglePlay,
                    onSeekBy = vm::seekBy,
                    onSeekTo = vm::seekTo,
                    onNext = vm::next,
                    onRetry = vm::retryTrack,
                    waveStyle = if (waveEnabled) waveStyle else null,
                    onWaveClick = { wavePicker = true },
                    output = outputs.firstOrNull { it.id == selectedOutput } ?: io.github.glugchik.listentogether.player.OutputDevices.automatic(outputs),
                    onOpenOutputs = { outputPicker = true },
                    sleepActive = sleepTimer != null,
                    onOpenSleep = { sleepSheet = true },
                    eqActive = soundNow.enabled,
                    onOpenEq = { eqSheet = true },
                    onReact = if (currentRoom != null) vm.client::react else null,
                )
                if (outputPicker) OutputPickerSheet(vm, onDismiss = { outputPicker = false })
                if (eqSheet) EqualizerSheet(vm, onDismiss = { eqSheet = false })
                if (sleepSheet) SleepTimerSheet(vm, inRoom = currentRoom != null, onDismiss = { sleepSheet = false })
                if (wavePicker) WavePickerDialog(vm, onDismiss = { wavePicker = false })
            }
        }

        // Текст песни поверх плеера
        AnimatedVisibility(
            visible = lyricsOpen && expanded && track != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            if (track != null) {
                LyricsScreen(vm, track, canControl, onClose = { lyricsOpen = false }, onSeekTo = vm::seekTo)
            }
        }

        // Очередь — на весь экран поверх (открывается из плеера и из комнаты)
        AnimatedVisibility(
            visible = queueOpen,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            QueueScreen(
                vm,
                state = state,
                inRoom = currentRoom != null,
                canControl = canControl,
                onClose = { queueOpen = false },
                onOpenSearch = { expanded = false; vm.closeArtist(); tab = Tab.SEARCH },
            )
        }

        // «Мой QR» с виджета — окно с QR комнаты
        val showQr by vm.showQr.collectAsStateWithLifecycle()
        val qrContext = LocalContext.current
        if (showQr && currentRoom != null) {
            InviteDialog(currentRoom.code, onShare = { shareInvite(qrContext, currentRoom.code) }, onDismiss = vm::dismissQr)
        }

        // Знакомство при первом запуске — поверх всего
        val onboarding by vm.showOnboarding.collectAsStateWithLifecycle()
        if (onboarding) OnboardingScreen(vm)

        // Настройки — на весь экран поверх
        AnimatedVisibility(visible = settingsOpen, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            SettingsScreen(vm, onClose = { settingsOpen = false })
        }
        // Итоги прослушиваний — тоже на весь экран
        AnimatedVisibility(visible = statsOpen, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            StatsScreen(vm, onClose = { statsOpen = false })
        }

        // Импорт плейлиста (из библиотеки или «Поделиться → Unison»)
        ImportDialog(vm, onOpenPlaylist = { id -> expanded = false; queueOpen = false; vm.closeArtist(); openPlaylist = id; tab = Tab.LIBRARY })

        // Реакции друзей в комнате — летят поверх любого экрана.
        if (currentRoom != null) {
            io.github.glugchik.listentogether.ui.components.ReactionOverlay(vm.client.reactions) { id ->
                if (id == memberId) "Ты" else currentRoom.members.firstOrNull { it.id == id }?.nick
            }
        }

        // «Общий вкус»: друг просит поделиться любимыми — спрашиваем, ничего не отправляем без согласия.
        var tasteAskFrom by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) { vm.tasteAsks.collect { id -> tasteAskFrom = id } }
        val askNick = tasteAskFrom?.let { id -> currentRoom?.members?.firstOrNull { it.id == id }?.nick }
        if (askNick != null) {
            AlertDialog(
                onDismissRequest = { tasteAskFrom = null },
                title = { Text("Общий вкус") },
                text = { Text("$askNick собирает подборку для комнаты. Поделиться вашими любимыми песнями (до 12)? Их увидят только участники этой комнаты.") },
                confirmButton = { TextButton(onClick = { vm.shareMyTaste(); tasteAskFrom = null }) { Text("Поделиться") } },
                dismissButton = { TextButton(onClick = { tasteAskFrom = null }) { Text("Не сейчас") } },
            )
        }

        // Короткая подсказка («Добавлено в любимые»)
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 160.dp),
        ) {
            Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = RoundedCornerShape(12.dp)) {
                Text(toast.orEmpty(), color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }

    addToPlaylist?.let { AddToPlaylistDialog(vm, it, onDismiss = { addToPlaylist = null }) }
}

// ---------------- «Слушать вместе» ----------------

/** Вкладка «Вместе», пока вы не в комнате: что это и форма входа. */

/** Плавающая нижняя панель: только значки, выбранный — в «пилюле». */
@Composable
private fun FloatingNavBar(selected: Tab, inRoom: Boolean, queueSize: Int, onSelect: (Tab) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(32.dp),
        shadowElevation = 6.dp,
        modifier = Modifier
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 10.dp)
            .fillMaxWidth(),
    ) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.forEach { t ->
                val isSel = t == selected
                Surface(
                    onClick = { onSelect(t) },
                    shape = RoundedCornerShape(24.dp),
                    color = if (isSel) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.height(48.dp).width(if (isSel) 72.dp else 56.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val badge = when {
                            t == Tab.TOGETHER && inRoom -> "●"
                            else -> null
                        }
                        if (badge != null) {
                            BadgedBox(badge = { Badge { Text(badge) } }) { Icon(painterResource(t.icon), t.title) }
                        } else {
                            Icon(painterResource(t.icon), t.title)
                        }
                    }
                }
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
        // Пригласить: QR-код (друг сканирует обычной камерой) и ссылка в мессенджер.
        var inviteOpen by remember { mutableStateOf(false) }
        IconButton(onClick = { inviteOpen = true }) { Icon(painterResource(R.drawable.ic_qr_code), "Пригласить по QR-коду") }
        IconButton(onClick = { shareInvite(context, room.code) }) { Icon(painterResource(R.drawable.ic_share), "Отправить приглашение") }
        if (inviteOpen) InviteDialog(room.code, onShare = { shareInvite(context, room.code) }, onDismiss = { inviteOpen = false })
        IconButton(onClick = vm::leave) { Icon(painterResource(R.drawable.ic_logout), "Выйти из комнаты") }
    }
    if (connection == RoomClient.Connection.RECONNECTING) {
        Text("Связь потеряна, переподключаемся…", color = MaterialTheme.colorScheme.error)
    }
}

/** Ссылка-приглашение через любой мессенджер (стандартное окно Android, без разрешений). */
private fun shareInvite(context: android.content.Context, code: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(
            Intent.EXTRA_TEXT,
            "Заходи слушать музыку вместе в Unison!\n${io.github.glugchik.listentogether.room.InviteLinks.linkFor(code)}\nКод комнаты: $code",
        )
    context.startActivity(Intent.createChooser(send, "Пригласить в комнату"))
}

/**
 * QR-код комнаты: друг наводит обычную камеру телефона (или Google Lens), нажимает ссылку —
 * и Unison сам открывает комнату. Своей камеры приложению для этого не нужно.
 */
@Composable
private fun InviteDialog(code: String, onShare: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Пригласить в комнату") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                io.github.glugchik.listentogether.ui.components.QrCode(
                    io.github.glugchik.listentogether.room.InviteLinks.linkFor(code),
                    Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)),
                )
                Spacer(Modifier.height(12.dp))
                Text(code, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Пусть друг наведёт камеру телефона на код и нажмёт ссылку — Unison откроет комнату. " +
                        "Если приложения ещё нет, ссылка предложит его скачать.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        },
        confirmButton = { TextButton(onClick = onShare) { Text("Отправить ссылку") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

@Composable
private fun RoomTab(vm: RoomViewModel, room: RoomState, memberId: String?, isHost: Boolean, onOpenSearch: () -> Unit, onOpenQueue: () -> Unit) {
    var confirm by remember { mutableStateOf<Pair<String, MemberView>?>(null) }

    if (room.current != null || room.queue.isNotEmpty()) {
        Surface(onClick = onOpenQueue, color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_queue_music), null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Очередь комнаты", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (room.queue.isEmpty()) "Дальше пока ничего" else "Далее: ${room.queue.first().title} · всего ${room.queue.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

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

    TasteCard(vm, room, memberId)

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

/**
 * «Общий вкус»: каждый делится до 12 любимыми песнями, а приложение собирает подборку для всех —
 * сначала то, что нравится нескольким, потом общие исполнители, потом по очереди любимое каждого.
 */
@Composable
private fun TasteCard(vm: RoomViewModel, room: RoomState, memberId: String?) {
    val tastes by vm.tastes.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val shared = room.members.filter { it.id in tastes }
    val iShared = memberId != null && memberId in tastes
    Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_favorite), null, tint = scheme.primary)
                Text("Общий вкус", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 12.dp))
            }
            Text(
                when {
                    shared.isEmpty() -> "Соберите подборку из любимых песен всех в комнате: то, что нравится вам обоим, — первым."
                    else -> "Поделились: " + shared.joinToString(", ") { if (it.id == memberId) "вы" else it.nick } +
                        " (${shared.size} из ${room.members.size})"
                },
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shared.size >= 2) {
                    Button(onClick = vm::addTasteMix) { Text("Собрать подборку") }
                }
                if (!iShared) {
                    OutlinedButton(onClick = if (shared.isEmpty()) vm::startTaste else vm::shareMyTaste) {
                        Text(if (shared.isEmpty()) "Начать" else "Поделиться моими")
                    }
                } else if (shared.size < room.members.size) {
                    OutlinedButton(onClick = vm::startTaste) { Text("Напомнить всем") }
                }
            }
        }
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

// ---------------- Поиск ----------------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SearchPanel(vm: RoomViewModel) {
    val search by vm.search.collectAsStateWithLifecycle()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Text("Найти музыку", style = MaterialTheme.typography.titleMedium)
    // По умолчанию ищем везде; YouTube Music / SoundCloud — фильтр, если нужно одно место.
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf<MusicService?>(null) + MusicService.entries).forEach { svc ->
            FilterChip(
                selected = search.service == svc,
                onClick = { vm.setSearchService(svc) },
                label = { Text(svc?.title ?: "Везде") },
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
        // Нажали «Поиск» — прячем клавиатуру, чтобы были видны результаты.
        keyboardActions = KeyboardActions(onSearch = { vm.runSearch(); focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth(),
    )
    // Пустая строка поиска — показываем недавние запросы (вместо старых результатов).
    val recent by vm.recentSearches.collectAsStateWithLifecycle()
    if (search.query.isBlank() && !search.loading) {
        GenreTiles { q -> vm.quickSearch(q); focus.clearFocus() }
        if (recent.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Недавние", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::clearRecentSearches) { Text("Очистить") }
            }
            recent.forEach { q ->
                Surface(
                    onClick = { vm.quickSearch(q); focus.clearFocus() },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_history), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        // Только как обычный текст.
                        Text(q, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        IconButton(onClick = { vm.removeRecentSearch(q) }) {
                            Icon(painterResource(R.drawable.ic_close), "Убрать из недавних", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        return
    }
    search.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (search.artists.isNotEmpty() && !search.loading) {
        Text("Исполнители", style = MaterialTheme.typography.titleMedium)
        ArtistRow(vm, search.artists, size = 88.dp)
        if (search.results.isNotEmpty()) Text("Песни", style = MaterialTheme.typography.titleMedium)
    }
    search.results.forEach { r ->
        var menu by remember(r.url) { mutableStateOf(false) }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            // нажатие — играть, долгое нажатие — меню песни
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .combinedClickable(enabled = search.adding == null, onClick = { vm.playResult(r) }, onLongClick = { menu = true }),
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(r.thumbnailUrl, vm.imageLoader, size = 52.dp, corner = 10.dp, nowPlaying = LocalNowPlaying.current.isTrack(r.title, r.artist))
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    // При поиске «Везде» видно, откуда песня.
                    val source = if (search.service == null) (if (r.service == MusicService.YOUTUBE) "YouTube" else "SoundCloud") else null
                    val sub = listOfNotNull(r.artist, r.durationMs?.let(::formatTime), source).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                if (search.adding == r.url) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "Действия с треком") }
                    if (menu) SongSheet(vm, SongTarget.Result(r), onDismiss = { menu = false })
                }
            }
        }
    }
}

/** Жанры и настроения на пустом поиске: нажали — сразу ищем. */
private val GENRES = listOf(
    "Хиты" to "top hits 2026", "Рэп" to "русский рэп хиты", "Рок" to "rock classics", "Электроника" to "electronic music",
    "Чилл" to "chill lofi", "Для бега" to "running music", "Для учёбы" to "study music", "Инди" to "indie hits",
)

@Composable
private fun GenreTiles(onPick: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer, scheme.surfaceContainerHighest)
    Text("Жанры и настроения", style = MaterialTheme.typography.titleMedium)
    GENRES.chunked(2).forEachIndexed { row, pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEachIndexed { col, (label, query) ->
                Surface(
                    onClick = { onPick(query) },
                    color = colors[(row * 2 + col) % colors.size],
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).height(56.dp),
                ) {
                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
