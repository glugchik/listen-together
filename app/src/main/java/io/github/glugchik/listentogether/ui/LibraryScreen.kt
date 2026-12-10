package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.library.Library
import io.github.glugchik.listentogether.library.Playlist
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.sources.StreamSelector
import io.github.glugchik.listentogether.ui.components.ArtworkImage
import io.github.glugchik.listentogether.ui.components.formatTime

private enum class LibSection(val title: String) {
    PLAYLISTS("Плейлисты"), FAVORITES("Любимые"), ARTISTS("Исполнители"), HISTORY("История"),
}

/** Вкладка «Библиотека»: очередь, любимые, история и плейлисты. */
@Composable
fun LibraryTab(
    vm: RoomViewModel,
    openPlaylist: String?,
    onOpenPlaylist: (String?) -> Unit,
) {
    val lib by vm.library.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(LibSection.PLAYLISTS) }
    // Открыли плейлист (например, с главной) — показываем раздел «Плейлисты».
    val section = if (openPlaylist != null) LibSection.PLAYLISTS else chosen
    var addTo by remember { mutableStateOf<SavedTrack?>(null) }

    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LibSection.entries.forEach { s ->
            FilterChip(
                selected = section == s,
                onClick = { chosen = s; onOpenPlaylist(null) },
                label = { Text(s.title) },
            )
        }
    }

    when (section) {
        LibSection.FAVORITES -> {
            if (lib.favorites.isEmpty()) {
                EmptyHint(R.drawable.ic_favorite_border, "Здесь будут любимые песни", "Нажмите ♡ на экране плеера, чтобы добавить песню")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${lib.favorites.size} ${tracksWord(lib.favorites.size)}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { vm.playList(lib.favorites, "Любимые") }) {
                        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
                        Text("  Слушать все")
                    }
                }
                lib.favorites.forEachIndexed { i, t ->
                    SavedTrackRow(vm, t, onPlay = { vm.playFromList(lib.favorites, i, "Любимые") }, onAddToPlaylist = { addTo = t }, removeLabel = "Убрать из любимых", onRemove = { vm.removeFavorite(t.trackId) })
                }
            }
        }

        LibSection.ARTISTS -> {
            if (lib.artists.isEmpty()) {
                EmptyHint(R.drawable.ic_people, "Нет подписок", "Найдите исполнителя в поиске и нажмите «Подписаться» на его странице")
            } else {
                lib.artists.forEach { a ->
                    Surface(
                        onClick = { vm.openArtist(a) },
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtistAvatar(vm, a.avatarUrl, 56.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(a.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Исполнитель · ${a.service.title}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        LibSection.HISTORY -> {
            if (lib.history.isEmpty()) {
                EmptyHint(R.drawable.ic_history, "История пуста", "Здесь появятся песни, которые вы слушали — одни или в комнате")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Недавно слушали", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = vm::clearHistory) { Text("Очистить") }
                }
                lib.history.forEachIndexed { i, t ->
                    SavedTrackRow(vm, t, onPlay = { vm.playFromList(lib.history, i, "Недавно слушали") }, onAddToPlaylist = { addTo = t }, removeLabel = "Убрать из истории", onRemove = { vm.removeFromHistory(t.trackId) })
                }
            }
        }

        LibSection.PLAYLISTS -> {
            val playlist = lib.playlists.firstOrNull { it.id == openPlaylist }
            if (playlist != null) {
                PlaylistDetail(vm, playlist, onBack = { onOpenPlaylist(null) }, onAddToPlaylist = { addTo = it })
            } else {
                OutlinedButton(onClick = { vm.openImport() }, modifier = Modifier.fillMaxWidth()) { Text("Импорт из Spotify или SoundCloud") }
                PlaylistGrid(vm, lib.playlists, lib.favorites.size, onOpen = onOpenPlaylist, onOpenFavorites = { chosen = LibSection.FAVORITES })
            }
        }
    }

    addTo?.let { AddToPlaylistDialog(vm, it, onDismiss = { addTo = null }) }
}

@Composable
private fun EmptyHint(icon: Int, title: String, text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Строка трека: нажать — играть; «⋮» — в очередь, в плейлист, удалить. */
@Composable
private fun SavedTrackRow(
    vm: RoomViewModel,
    track: SavedTrack,
    onPlay: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    removeLabel: String,
    onRemove: () -> Unit,
    extraItems: @Composable (close: () -> Unit) -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        onClick = onPlay,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(track.artworkUrl ?: vm.artworkFor(track.trackId), vm.imageLoader, size = 52.dp, corner = 10.dp, nowPlaying = io.github.glugchik.listentogether.ui.components.LocalNowPlaying.current.isTrack(track.trackId))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                // Названия и исполнители — только как обычный текст.
                Text(track.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(track.artist, track.durationMs?.let(::formatTime)).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "Действия с треком") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Играть следующим") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; vm.playNextSaved(track) },
                    )
                    DropdownMenuItem(
                        text = { Text("В очередь") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_queue_music), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; vm.enqueueSaved(track) },
                    )
                    val fav = vm.library.value.favorites.any { it.trackId == track.trackId }
                    DropdownMenuItem(
                        text = { Text(if (fav) "Убрать из любимых" else "В любимые") },
                        leadingIcon = { Icon(painterResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; vm.toggleFavorite(track) },
                    )
                    if (onAddToPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("В плейлист…") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_playlist_add), null, Modifier.size(20.dp)) },
                            onClick = { menu = false; onAddToPlaylist() },
                        )
                    }
                    if (track.artist != null) {
                        DropdownMenuItem(
                            text = { Text("Перейти к исполнителю") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_people), null, Modifier.size(20.dp)) },
                            onClick = { menu = false; vm.openArtistOf(track.trackId, track.artist) },
                        )
                    }
                    extraItems { menu = false }
                    DropdownMenuItem(
                        text = { Text(removeLabel) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp)) },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
        }
    }
}

// ---------------- Плейлисты ----------------

/** Плейлисты плитками в две колонки: «Любимые», ваши плейлисты и «Создать». */
@Composable
private fun PlaylistGrid(vm: RoomViewModel, playlists: List<Playlist>, favoritesCount: Int, onOpen: (String) -> Unit, onOpenFavorites: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val tiles: List<@Composable (Modifier) -> Unit> = buildList {
        add { m ->
            Tile(m, title = "Любимые", subtitle = "$favoritesCount ${tracksWord(favoritesCount)} · автоплейлист", onClick = onOpenFavorites) {
                FavoritesCover(size = null)
            }
        }
        playlists.forEach { p ->
            add { m ->
                Tile(m, title = p.name, subtitle = "${p.tracks.size} ${tracksWord(p.tracks.size)}", onClick = { onOpen(p.id) }) {
                    BoxWithConstraints { PlaylistCover(vm, p, maxWidth) }
                }
            }
        }
        add { m ->
            Tile(m, title = "Новый плейлист", subtitle = "Собрать свою подборку", onClick = { creating = true }) {
                Box(
                    Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_add), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    tiles.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { tile -> tile(Modifier.weight(1f)) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    if (creating) {
        NameDialog("Новый плейлист", initial = "", confirm = "Создать", onDismiss = { creating = false }) { name ->
            if (vm.createPlaylist(name, null)) creating = false
        }
    }
}

@Composable
private fun Tile(modifier: Modifier, title: String, subtitle: String, onClick: () -> Unit, cover: @Composable () -> Unit) {
    Column(modifier) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        ) { cover() }
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlaylistDetail(vm: RoomViewModel, p: Playlist, onBack: () -> Unit, onAddToPlaylist: (SavedTrack) -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), "Назад к плейлистам") }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { renaming = true }) { Icon(painterResource(R.drawable.ic_edit), "Переименовать") }
        IconButton(onClick = { deleting = true }) { Icon(painterResource(R.drawable.ic_delete), "Удалить плейлист") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(18.dp)) { PlaylistCover(vm, p, 128.dp) }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(p.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${p.tracks.size} ${tracksWord(p.tracks.size)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (p.tracks.isEmpty()) {
        EmptyHint(R.drawable.ic_playlist_add, "Плейлист пуст", "Добавляйте песни через «⋮ → В плейлист…» в истории, любимых или кнопкой на экране плеера")
    } else {
        Button(onClick = { vm.playList(p.tracks, p.name) }) {
            Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
            Text("  Слушать")
        }
        p.tracks.forEachIndexed { i, t ->
            SavedTrackRow(
                vm, t,
                onPlay = { vm.playFromList(p.tracks, i, p.name) },
                onAddToPlaylist = { onAddToPlaylist(t) },
                removeLabel = "Убрать из плейлиста",
                onRemove = { vm.removeFromPlaylist(p.id, t.trackId) },
                extraItems = { close ->
                    if (i > 0) DropdownMenuItem(text = { Text("Выше") }, onClick = { close(); vm.moveInPlaylist(p.id, t.trackId, i - 1) })
                    if (i < p.tracks.lastIndex) DropdownMenuItem(text = { Text("Ниже") }, onClick = { close(); vm.moveInPlaylist(p.id, t.trackId, i + 1) })
                },
            )
        }
    }

    if (renaming) {
        NameDialog("Переименовать", initial = p.name, confirm = "Сохранить", onDismiss = { renaming = false }) {
            vm.renamePlaylist(p.id, it)
            renaming = false
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Удалить «${p.name}»?") },
            text = { Text("Сами песни останутся в истории и любимых.") },
            confirmButton = { TextButton(onClick = { deleting = false; onBack(); vm.deletePlaylist(p.id) }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Отмена") } },
        )
    }
}

/** Окно «Добавить в плейлист»: выбрать существующий или создать новый. */
@Composable
fun AddToPlaylistDialog(vm: RoomViewModel, track: SavedTrack, onDismiss: () -> Unit) {
    val lib by vm.library.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(lib.playlists.isEmpty()) }
    if (creating) {
        NameDialog("Новый плейлист", initial = "", confirm = "Создать", onDismiss = onDismiss) { name ->
            if (vm.createPlaylist(name, track)) onDismiss()
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("В плейлист") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                lib.playlists.forEach { p ->
                    TextButton(onClick = { vm.addToPlaylist(p.id, track); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                        Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${p.tracks.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text("Новый плейлист") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(Library.MAX_NAME) },
                label = { Text("Название") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Настройки: качество звука и автопродолжение. */
@Composable
fun SettingsDialog(vm: RoomViewModel, onDismiss: () -> Unit) {
    val quality by vm.quality.collectAsStateWithLifecycle()
    val autoplay by vm.autoplay.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Качество звука", style = MaterialTheme.typography.titleSmall)
                listOf(
                    StreamSelector.Quality.HIGH to ("Высокое" to "Opus ~160 кбит/с — лучший звук"),
                    StreamSelector.Quality.SAVER to ("Экономия трафика" to "Opus ~70 кбит/с — для мобильного интернета"),
                ).forEach { (q, text) ->
                    Surface(
                        onClick = { vm.setQuality(q) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (quality == q) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = quality == q, onClick = { vm.setQuality(q) })
                            Column(Modifier.padding(start = 4.dp)) {
                                Text(text.first, style = MaterialTheme.typography.bodyLarge)
                                Text(text.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Text(
                    "Действует со следующей песни. В комнате у всех всегда высокое качество — так звук не расходится.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Автопродолжение", style = MaterialTheme.typography.titleSmall)
                        Text("Похожие песни, когда очередь закончится", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = autoplay, onCheckedChange = vm::setAutoplay)
                }
                Spacer(Modifier.size(8.dp))
                WaveSettings(vm)
                Spacer(Modifier.size(8.dp))
                // Виджет: Android сам предложит поставить его на рабочий стол (если оболочка это умеет).
                val context = androidx.compose.ui.platform.LocalContext.current
                OutlinedButton(onClick = {
                    val mgr = android.appwidget.AppWidgetManager.getInstance(context)
                    val ok = mgr.isRequestPinAppWidgetSupported &&
                        mgr.requestPinAppWidget(
                            android.content.ComponentName(context, io.github.glugchik.listentogether.widget.PlayerWidgetProvider::class.java),
                            null,
                            null,
                        )
                    if (!ok) {
                        android.widget.Toast.makeText(
                            context,
                            "Удерживайте пустое место на рабочем столе → Виджеты → Unison",
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Добавить виджет на экран") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

/** Свич и выбор вида волны с живыми примерами. */
@Composable
fun WaveSettings(vm: RoomViewModel) {
    val enabled by vm.waveEnabled.collectAsStateWithLifecycle()
    val style by vm.waveStyle.collectAsStateWithLifecycle()
    io.github.glugchik.listentogether.ui.components.WaveStylePicker(
        enabled = enabled,
        selected = style,
        onEnabledChange = vm::setWaveEnabled,
        onSelect = vm::setWaveStyle,
    )
}

/** То же самое отдельным окном — открывается нажатием на волну в плеере. */
@Composable
fun WavePickerDialog(vm: RoomViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вид волны") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { WaveSettings(vm) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}
