package io.github.glugchik.listentogether.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.sources.ArtistRef
import io.github.glugchik.listentogether.ui.components.ArtworkImage
import io.github.glugchik.listentogether.ui.components.formatTime

/** Круглое фото исполнителя. */
@Composable
fun ArtistAvatar(vm: RoomViewModel, url: String?, size: Dp) {
    ArtworkImage(url, vm.imageLoader, size = size, corner = size / 2)
}

/** Ряд исполнителей кружочками (поиск, главная, библиотека). */
@Composable
fun ArtistRow(vm: RoomViewModel, artists: List<ArtistRef>, size: Dp = 96.dp) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        artists.forEach { a ->
            Column(
                Modifier.width(size).clip(RoundedCornerShape(16.dp)).clickable { vm.openArtist(a) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ArtistAvatar(vm, a.avatarUrl, size)
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Имена — только как обычный текст.
                    Text(
                        a.name,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (a.verified) VerifiedBadge(14.dp)
                }
            }
        }
    }
}

/** Галочка «настоящий артист» (так её показывает сам SoundCloud). */
@Composable
private fun VerifiedBadge(size: Dp) {
    Icon(
        painterResource(R.drawable.ic_verified),
        contentDescription = "Подтверждённый артист",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 3.dp).size(size),
    )
}

/** Страница исполнителя: фото, «Слушать», «Перемешать», «Подписаться», популярные треки. */
@Composable
fun ArtistScreen(vm: RoomViewModel) {
    val ui by vm.artist.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val state = ui ?: return
    BackHandler(onBack = vm::closeArtist)
    val scheme = MaterialTheme.colorScheme
    val page = state.page

    // Вся строка «← Исполнитель» — большая кнопка «Назад», чтобы легко попасть пальцем.
    Surface(
        onClick = vm::closeArtist,
        shape = RoundedCornerShape(28.dp),
        color = scheme.surfaceContainer,
        modifier = Modifier.padding(top = 4.dp).height(52.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 20.dp)) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Назад", modifier = Modifier.size(26.dp))
            Text("  Назад", style = MaterialTheme.typography.titleMedium)
        }
    }

    // Шапка: фото на фоне цветного градиента.
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.background)), RoundedCornerShape(28.dp))
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ArtistAvatar(vm, page?.avatarUrl ?: state.ref.avatarUrl, 168.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                state.ref.name,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val sub = listOfNotNull(
                page?.subscribers?.let { formatCount(it) + " подписчиков" },
                state.ref.service.title,
            ).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            if (state.ref.verified) {
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    VerifiedBadge(16.dp)
                    Text("Подтверждённый артист", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                }
            }
        }
    }

    when {
        state.loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator()
        }
        state.error != null -> Text(state.error, color = scheme.error)
        page != null -> {
            val following = state.ref.url.isNotEmpty() && lib.artists.any { it.url == state.ref.url }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { vm.toggleFollow(state.ref) }) {
                    Text(if (following) "Вы подписаны" else "Подписаться")
                }
                Spacer(Modifier.weight(1f))
                // Уже играет этот исполнитель — кнопки управляют им (пауза, перемешивание), а не запускают заново.
                val active by vm.active.collectAsStateWithLifecycle()
                val extras by vm.extras.collectAsStateWithLifecycle()
                val inRoom = vm.client.room.collectAsStateWithLifecycle().value != null
                val thisArtistPlaying = !inRoom && active?.current != null && extras.contextName == state.ref.name
                val isPlaying = thisArtistPlaying && active?.isPlaying == true
                val shuffleOn = thisArtistPlaying && extras.shuffle
                Surface(
                    onClick = { if (thisArtistPlaying) vm.toggleShuffle() else vm.playArtist(shuffle = true) },
                    shape = CircleShape,
                    color = if (shuffleOn) scheme.secondaryContainer else scheme.surfaceContainerHigh,
                    contentColor = if (shuffleOn) scheme.primary else scheme.onSurface,
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_shuffle), if (shuffleOn) "Перемешивание включено" else "Перемешать") }
                }
                Surface(
                    onClick = { if (thisArtistPlaying) vm.togglePlay() else vm.playArtist(shuffle = false) },
                    shape = CircleShape,
                    color = scheme.primary,
                    contentColor = scheme.onPrimary,
                    modifier = Modifier.size(60.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            if (isPlaying) "Пауза" else "Слушать",
                            Modifier.size(32.dp),
                        )
                    }
                }
            }

            Text("Популярные треки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (page.tracks.isEmpty()) Text("Треков не нашлось", color = scheme.onSurfaceVariant)
            page.tracks.forEachIndexed { i, r ->
                var menu by remember { mutableStateOf(false) }
                Surface(
                    onClick = { vm.playFromResults(page.tracks, r, state.ref.name, artistMode = true) },
                    enabled = search.adding == null,
                    color = scheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", style = MaterialTheme.typography.titleSmall, color = scheme.onSurfaceVariant, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
                        ArtworkImage(r.thumbnailUrl, vm.imageLoader, size = 48.dp, corner = 10.dp, nowPlaying = io.github.glugchik.listentogether.ui.components.LocalNowPlaying.current.isTrack(r.title, r.artist))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOfNotNull(r.artist, r.durationMs?.let(::formatTime)).joinToString(" · ")
                            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                        if (search.adding == r.url) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        } else {
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "Действия с треком") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Играть следующим") }, onClick = { menu = false; vm.enqueueResult(r, next = true) })
                                    DropdownMenuItem(text = { Text("В очередь") }, onClick = { menu = false; vm.enqueueResult(r, next = false) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 1234567 → «1,2 млн». */
fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1f млн".format(n / 1_000_000.0).replace(".0 ", " ")
    n >= 1_000 -> "%.0f тыс.".format(n / 1_000.0)
    else -> n.toString()
}
