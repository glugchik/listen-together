package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.height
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
    PLAYLISTS("Плейлисты"), ARTISTS("Артисты"), FAVORITES("Любимые"), HISTORY("История"),
}

/** Вкладка «Библиотека»: очередь, любимые, история и плейлисты. */
@Composable
fun LibraryTab(
    vm: RoomViewModel,
    openPlaylist: String?,
    onOpenPlaylist: (String?) -> Unit,
) {
    val lib by vm.library.collectAsStateWithLifecycle()
    // Раздел хранится во ViewModel — так плитки на Главной открывают нужный раздел.
    val chosenIndex by vm.librarySection.collectAsStateWithLifecycle()
    val chosen = LibSection.entries.getOrElse(chosenIndex) { LibSection.PLAYLISTS }
    // Открыли плейлист (например, с главной) — показываем раздел «Плейлисты».
    val section = if (openPlaylist != null) LibSection.PLAYLISTS else chosen
    var addTo by remember { mutableStateOf<SavedTrack?>(null) }

    // Все четыре раздела — в одной «таблетке», ничего не уезжает за край и не обрезается.
    SegmentedTabs(
        items = LibSection.entries.map { it.title },
        selected = section.ordinal,
        onSelect = { i -> vm.setLibrarySection(i); onOpenPlaylist(null) },
    )

    // Поиск по библиотеке: по названию, исполнителю или имени плейлиста (когда есть что искать).
    var query by rememberSaveable { mutableStateOf("") }
    val hasItems = lib.favorites.size + lib.history.size + lib.playlists.size + lib.artists.size > 8
    if (openPlaylist == null && (hasItems || query.isNotEmpty())) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            placeholder = { Text("Найти в библиотеке") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_close), "Очистить") } },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val q = query.trim().lowercase()
    fun SavedTrack.matches() = title.lowercase().contains(q) || artist?.lowercase()?.contains(q) == true
    val view = if (q.isEmpty()) lib else lib.copy(
        favorites = lib.favorites.filter { it.matches() },
        history = lib.history.filter { it.matches() },
        artists = lib.artists.filter { it.name.lowercase().contains(q) },
        playlists = lib.playlists.filter { p -> p.name.lowercase().contains(q) || p.tracks.any { it.matches() } },
    )


    when (section) {
        LibSection.FAVORITES -> {
            if (view.favorites.isEmpty()) {
                EmptyHint(R.drawable.ic_favorite_border, "Здесь будут любимые песни", "Нажмите ♡ на экране плеера, чтобы добавить песню")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${view.favorites.size} ${tracksWord(view.favorites.size)}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { vm.playList(view.favorites, "Любимые") }) {
                        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
                        Text("  Слушать все")
                    }
                }
                var shown by rememberSaveable { mutableStateOf(PAGE) }
                view.favorites.take(shown).forEachIndexed { i, t ->
                    SavedTrackRow(vm, t, onPlay = { vm.playFromList(view.favorites, i, "Любимые") }, onAddToPlaylist = { addTo = t }, removeLabel = "Убрать из любимых", onRemove = { vm.removeFavorite(t.trackId) })
                }
                ShowMore(view.favorites.size, shown) { shown += PAGE }
            }
        }

        LibSection.ARTISTS -> {
            if (view.artists.isEmpty()) {
                EmptyHint(R.drawable.ic_people, "Нет подписок", "Найдите исполнителя в поиске и нажмите «Подписаться» на его странице")
            } else {
                view.artists.forEach { a ->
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
            if (view.history.isEmpty()) {
                EmptyHint(R.drawable.ic_history, "История пуста", "Здесь появятся песни, которые вы слушали — одни или в комнате")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Недавно слушали", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = vm::clearHistory) { Text("Очистить") }
                }
                var shown by rememberSaveable { mutableStateOf(PAGE) }
                view.history.take(shown).forEachIndexed { i, t ->
                    SavedTrackRow(vm, t, onPlay = { vm.playFromList(view.history, i, "Недавно слушали") }, onAddToPlaylist = { addTo = t }, removeLabel = "Убрать из истории", onRemove = { vm.removeFromHistory(t.trackId) })
                }
                ShowMore(view.history.size, shown) { shown += PAGE }
            }
        }

        LibSection.PLAYLISTS -> {
            val playlist = lib.playlists.firstOrNull { it.id == openPlaylist }
            if (playlist != null) {
                PlaylistDetail(vm, playlist, onBack = { onOpenPlaylist(null) }, onAddToPlaylist = { addTo = it })
            } else {
                OutlinedButton(onClick = { vm.openImport() }, modifier = Modifier.fillMaxWidth()) { Text("Импорт из Spotify или SoundCloud") }
                PlaylistGrid(vm, view.playlists, view.favorites.size, onOpen = onOpenPlaylist, onOpenFavorites = { vm.setLibrarySection(LibSection.FAVORITES.ordinal) })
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
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SavedTrackRow(
    vm: RoomViewModel,
    track: SavedTrack,
    onPlay: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    removeLabel: String,
    onRemove: () -> Unit,
    extra: List<SongAction> = emptyList(),
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            // нажатие — играть, долгое нажатие — меню песни
            .combinedClickable(onClick = onPlay, onLongClick = { menu = true }),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(track.artworkUrl ?: vm.artworkFor(track.trackId), vm.imageLoader, size = 52.dp, corner = 10.dp, nowPlaying = io.github.glugchik.listentogether.ui.components.LocalNowPlaying.current.isTrack(track.trackId))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                // Названия и исполнители — только как обычный текст.
                Text(track.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(track.artist, track.durationMs?.let(::formatTime)).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "Действия с треком") }
        }
    }
    if (menu) SongSheet(vm, SongTarget.Saved(track), onDismiss = { menu = false }, removeLabel = removeLabel, onRemove = onRemove, extra = extra)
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
                extra = listOfNotNull(
                    if (i > 0) SongAction("Поднять выше", R.drawable.ic_expand_more, { vm.moveInPlaylist(p.id, t.trackId, i - 1) }) else null,
                    if (i < p.tracks.lastIndex) SongAction("Опустить ниже", R.drawable.ic_expand_more, { vm.moveInPlaylist(p.id, t.trackId, i + 1) }) else null,
                ),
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

/** Переключатель разделов: одна скруглённая полоса, выбранный раздел подсвечен. */
@Composable
fun SegmentedTabs(items: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainerHigh, shape = RoundedCornerShape(50), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp)) {
            items.forEachIndexed { i, label ->
                val isSel = i == selected
                Surface(
                    onClick = { onSelect(i) },
                    shape = RoundedCornerShape(50),
                    color = if (isSel) scheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (isSel) scheme.onPrimary else scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).height(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Длинные списки показываем порциями — так раздел открывается сразу. */
private const val PAGE = 30

@Composable
private fun ShowMore(total: Int, shown: Int, onMore: () -> Unit) {
    if (total > shown) {
        OutlinedButton(onClick = onMore, modifier = Modifier.fillMaxWidth()) { Text("Показать ещё (${total - shown})") }
    }
}
