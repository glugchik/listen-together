package io.github.glugchik.listentogether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.library.Playlist
import io.github.glugchik.listentogether.library.SavedTrack
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.ui.components.ArtworkImage

/** Быстрые подборки на главной: нажал — открылся поиск с этим запросом. */
private val MOODS = listOf(
    "Хиты" to "популярные хиты",
    "Для бега" to "музыка для бега",
    "Чилл" to "chill music",
    "Для учёбы" to "lofi study",
    "Вечеринка" to "party hits",
    "Грустное" to "грустные песни",
    "Рок" to "rock classics",
)

/** Приветствие по времени суток. */
fun greeting(): String = when (java.time.LocalTime.now().hour) {
    in 5..11 -> "Доброе утро"
    in 12..17 -> "Добрый день"
    in 18..22 -> "Добрый вечер"
    else -> "Доброй ночи"
}

/** Главная: поиск, подборки, «Слушать снова», любимые, плейлисты. */
@Composable
fun HomeScreen(
    vm: RoomViewModel,
    room: RoomState?,
    onOpenSearch: () -> Unit,
    onOpenTogether: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenLibrarySection: (Int) -> Unit = {},
    onOpenStats: () -> Unit = {},
) {
    val lib by vm.library.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val nick by vm.nick.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme

    Spacer(Modifier.height(4.dp))
    // Приветствие и значок профиля (там настройки).
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(greeting(), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Text(
                nick.ifBlank { "Что послушаем?" },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(onClick = onOpenSettings, shape = CircleShape, color = scheme.primaryContainer, modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) {
                val initial = nick.trim().take(1).uppercase()
                if (initial.isNotEmpty()) {
                    Text(initial, style = MaterialTheme.typography.titleLarge, color = scheme.onPrimaryContainer)
                } else {
                    Icon(painterResource(R.drawable.ic_settings), "Настройки", tint = scheme.onPrimaryContainer)
                }
            }
        }
    }

    // Поиск — на всю ширину
    Surface(onClick = onOpenSearch, color = scheme.surfaceContainerHigh, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_search), null, tint = scheme.onSurfaceVariant)
            Text("  Поиск песен и исполнителей", color = scheme.onSurfaceVariant)
        }
    }

    UpdateBanner(vm)

    // «Продолжить»: последняя песня одним нажатием (когда сейчас ничего не играет).
    val last = lib.history.firstOrNull()
    if (active?.current == null && last != null) {
        Surface(
            onClick = { vm.playFromList(lib.history, 0, "Недавно слушали") },
            color = scheme.secondaryContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(last.artworkUrl ?: vm.artworkFor(last.trackId), vm.imageLoader, size = 64.dp, corner = 14.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Продолжить", style = MaterialTheme.typography.labelMedium, color = scheme.onSecondaryContainer)
                    Text(last.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = scheme.onSecondaryContainer)
                    last.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = scheme.onSecondaryContainer) }
                }
                Box(Modifier.size(48.dp).background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_play), "Играть", tint = scheme.onPrimary)
                }
            }
        }
    }

    // Быстрый доступ: 4 плитки
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(R.drawable.ic_favorite, "Любимые", if (lib.favorites.isEmpty()) "пока пусто" else "${lib.favorites.size} ${tracksWord(lib.favorites.size)}", Modifier.weight(1f)) { onOpenLibrarySection(2) }
            QuickTile(R.drawable.ic_history, "История", if (lib.history.isEmpty()) "пока пусто" else "${lib.history.size} ${tracksWord(lib.history.size)}", Modifier.weight(1f)) { onOpenLibrarySection(3) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(R.drawable.ic_queue_music, "Плейлисты", if (lib.playlists.isEmpty()) "создать" else "${lib.playlists.size}", Modifier.weight(1f)) { onOpenLibrarySection(0) }
            QuickTile(
                R.drawable.ic_people,
                if (room != null) "Комната ${room.code}" else "Слушать вместе",
                if (room != null) "${room.members.size} ${peopleWord(room.members.size)}" else "с друзьями",
                Modifier.weight(1f),
                highlighted = room != null,
                onClick = onOpenTogether,
            )
        }
    }

    // Итоги недели — маленькая карточка, открывает экран «Итоги»
    val statsData by vm.statsData.collectAsStateWithLifecycle()
    val week = androidx.compose.runtime.remember(statsData) { vm.statsSummary(io.github.glugchik.listentogether.library.StatsPeriod.WEEK) }
    Surface(onClick = onOpenStats, color = scheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_bar_chart), null, Modifier.size(28.dp), tint = scheme.primary)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Итоги", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (week.totalMs == 0L) "сколько и что вы слушаете"
                    else "${minutesText(week.totalMs)} за неделю" + (week.topArtists.firstOrNull()?.let { " · чаще всего ${it.name}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = scheme.onSurfaceVariant)
        }
    }

    // Настроения
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MOODS.forEach { (label, query) ->
            Surface(onClick = { vm.quickSearch(query); onOpenSearch() }, color = scheme.surfaceContainer, shape = RoundedCornerShape(12.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }

    if (lib.history.isEmpty() && lib.favorites.isEmpty() && lib.playlists.isEmpty() && lib.artists.isEmpty()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Здесь появится ваша музыка", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Найдите песню в YouTube Music или SoundCloud — или поделитесь ссылкой из их приложений. " +
                        "Прослушанное и любимое будет здесь.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onOpenSearch) {
                    Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp))
                    Text("  Найти музыку")
                }
            }
        }
        return
    }

    if (lib.history.isNotEmpty()) {
        SectionHeader("Слушать снова", action = "Все", onAction = onOpenLibrary)
        TrackCarousel(vm, lib.history.take(30), "Недавно слушали", size = 150.dp)
    }

    val recs by vm.recs.collectAsStateWithLifecycle()
    recs?.let { r ->
        SectionHeader("Похоже на «${r.basedOn.take(30)}»")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            r.tracks.forEach { t ->
                Column(Modifier.width(140.dp).clip(RoundedCornerShape(18.dp)).clickable { vm.playFromResults(r.tracks, t, "Похоже на: ${r.basedOn.take(40)}") }) {
                    ArtworkImage(t.thumbnailUrl, vm.imageLoader, size = 140.dp, corner = 18.dp, nowPlaying = io.github.glugchik.listentogether.ui.components.LocalNowPlaying.current.isTrack(t.title, t.artist))
                    Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    t.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }

    if (lib.artists.isNotEmpty()) {
        SectionHeader("Ваши исполнители")
        ArtistRow(vm, lib.artists.take(20), size = 104.dp)
    }

    if (lib.favorites.isNotEmpty()) {
        SectionHeader("Любимые", action = "Слушать все", onAction = { vm.playList(lib.favorites, "Любимые") })
        TrackCarousel(vm, lib.favorites, "Любимые", size = 128.dp, show = 15)
    }

    if (lib.playlists.isNotEmpty()) {
        SectionHeader("Ваши плейлисты", action = "Все", onAction = onOpenLibrary)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            lib.playlists.forEach { p ->
                Column(Modifier.width(140.dp).clip(RoundedCornerShape(18.dp)).clickable { onOpenPlaylist(p.id) }) {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        PlaylistCover(vm, p, 140.dp)
                    }
                    Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(
                        "${p.tracks.size} ${tracksWord(p.tracks.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) {
            Surface(onClick = onAction, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(action, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
}

/** Горизонтальная лента больших обложек. Нажатие — играть. */
@Composable
private fun TrackCarousel(vm: RoomViewModel, tracks: List<SavedTrack>, name: String, size: Dp, show: Int = 15) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Нажали — играет эта песня, а дальше следующие из этого же списка.
        tracks.take(show).forEachIndexed { i, t ->
            Column(Modifier.width(size).clip(RoundedCornerShape(18.dp)).clickable { vm.playFromList(tracks, i, name) }) {
                ArtworkImage(t.artworkUrl ?: vm.artworkFor(t.trackId), vm.imageLoader, size = size, corner = 18.dp, nowPlaying = io.github.glugchik.listentogether.ui.components.LocalNowPlaying.current.isTrack(t.trackId))
                // Названия — только как обычный текст.
                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                t.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Обложка плейлиста: мозаика 2×2 из первых четырёх треков или одна обложка. */
@Composable
fun PlaylistCover(vm: RoomViewModel, p: Playlist, size: Dp) {
    val arts = p.tracks.take(4).map { it.artworkUrl ?: vm.artworkFor(it.trackId) }
    if (arts.size < 4) {
        ArtworkImage(arts.firstOrNull(), vm.imageLoader, size = size, corner = 18.dp)
    } else {
        val half = size / 2
        Column {
            Row { ArtworkImage(arts[0], vm.imageLoader, half, 0.dp); ArtworkImage(arts[1], vm.imageLoader, half, 0.dp) }
            Row { ArtworkImage(arts[2], vm.imageLoader, half, 0.dp); ArtworkImage(arts[3], vm.imageLoader, half, 0.dp) }
        }
    }
}

/** Обложка автоплейлиста «Любимые»: градиент и сердце. */
@Composable
fun FavoritesCover(size: Dp?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        (if (size != null) modifier.size(size) else modifier.fillMaxSize())
            .background(Brush.linearGradient(listOf(scheme.primary, scheme.primaryContainer))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_favorite), null, Modifier.fillMaxSize(0.42f), tint = scheme.onPrimary)
    }
}

/** На главной, когда вы в комнате: код и сколько людей слушают. */
@Composable
private fun RoomBanner(room: RoomState, onOpen: () -> Unit) {
    Surface(onClick = onOpen, color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_people), null, tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Слушаете вместе · ${room.code}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("${room.members.size} ${peopleWord(room.members.size)} в комнате", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text("Открыть", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** Плитка быстрого доступа на Главной. */
@Composable
private fun QuickTile(icon: Int, title: String, subtitle: String, modifier: Modifier = Modifier, highlighted: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (highlighted) scheme.primary else scheme.surfaceContainer,
        contentColor = if (highlighted) scheme.onPrimary else scheme.onSurface,
        modifier = modifier.height(64.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = if (highlighted) scheme.onPrimary else scheme.primary)
            Column(Modifier.padding(start = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = if (highlighted) scheme.onPrimary else scheme.onSurfaceVariant)
            }
        }
    }
}

/** Небольшое приглашение «Слушать вместе». */
@Composable
private fun TogetherPromo(onOpen: () -> Unit) {
    Surface(onClick = onOpen, color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_people), null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Слушать вместе", style = MaterialTheme.typography.titleMedium)
                Text("Музыка играет у друзей одновременно", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

fun tracksWord(n: Int): String = plural(n, "трек", "трека", "треков")
fun peopleWord(n: Int): String = plural(n, "человек", "человека", "человек")

private fun plural(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10
    val m100 = n % 100
    return when {
        m10 == 1 && m100 != 11 -> one
        m10 in 2..4 && m100 !in 12..14 -> few
        else -> many
    }
}

/**
 * «Вышла новая версия»: кнопка только открывает страницу релиза на GitHub в браузере.
 * Скачать и установить файл человек решает сам.
 */
@Composable
private fun UpdateBanner(vm: RoomViewModel) {
    val update by vm.update.collectAsStateWithLifecycle()
    val info = update ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Вышла Unison ${info.version}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                Text(
                    "Скачайте и поставьте поверх — библиотека сохранится",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            androidx.compose.material3.TextButton(onClick = {
                // адрес уже проверен: только страница релизов нашего репозитория
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(info.pageUrl)))
                }
            }) { Text("Обновить") }
            androidx.compose.material3.IconButton(onClick = vm::dismissUpdate) { Icon(painterResource(R.drawable.ic_close), "Позже") }
        }
    }
}
