package io.github.glugchik.listentogether.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.QueueItem
import kotlinx.coroutines.delay

/**
 * Текст песни на весь экран: текущая строка подсвечена и держится в центре.
 * Позиция берётся у плеера, а он в комнате идёт в такт общему времени — поэтому текст у всех одинаковый.
 */
@Composable
fun LyricsScreen(
    vm: RoomViewModel,
    track: QueueItem,
    canControl: Boolean,
    onClose: () -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    BackHandler(onBack = onClose)
    val ui by vm.lyrics.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(track.trackId) { vm.loadLyrics(track) }

    // Позицию спрашиваем у плеера 20 раз в секунду — строки меняются точно в такт.
    var position by remember { mutableLongStateOf(0L) }
    var posterOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            position = vm.playerPositionMs()
            delay(50)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.background))),
    ) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(56.dp)) {
                    Icon(painterResource(R.drawable.ic_expand_more), "Закрыть текст", Modifier.size(30.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    track.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1) }
                }
                val ready = ui?.takeIf { it.trackId == track.trackId }?.lyrics?.let { posterLines(it).isNotEmpty() } == true
                if (ready) {
                    FilledTonalButton(onClick = { posterOpen = true }) { Text("Постер") }
                }
                Spacer(Modifier.width(8.dp))
            }

            val state = ui?.takeIf { it.trackId == track.trackId }
            val lyrics = state?.lyrics
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state == null || state.loading -> Center { CircularProgressIndicator() }
                    state.error != null -> Center {
                        Text(state.error, color = scheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = { vm.loadLyrics(track, force = true) }) { Text("Повторить") }
                    }
                    lyrics == null || lyrics.isEmpty -> Center {
                        Text("Текст не найден", style = MaterialTheme.typography.titleLarge)
                        Text("Для этой песни в LRCLIB пока нет текста", color = scheme.onSurfaceVariant)
                    }
                    lyrics.instrumental && lyrics.synced.isNullOrEmpty() && lyrics.plain.isNullOrBlank() -> Center {
                        Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(48.dp), tint = scheme.primary)
                        Text("Песня без слов", style = MaterialTheme.typography.titleLarge)
                    }
                    !lyrics.synced.isNullOrEmpty() -> SyncedLyrics(lyrics.synced, lyrics.lineAt(position + LYRICS_LEAD_MS), canControl, onSeekTo)
                    else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text("Текст без синхронизации", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        // Только как обычный текст.
                        Text(lyrics.plain.orEmpty(), style = MaterialTheme.typography.titleLarge, lineHeight = MaterialTheme.typography.titleLarge.lineHeight * 1.2f)
                    }
                }
            }
            Text(
                "Текст: LRCLIB",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        val lyricsNow = ui?.takeIf { it.trackId == track.trackId }?.lyrics
        if (posterOpen && lyricsNow != null) {
            val lines = remember(lyricsNow) { posterLines(lyricsNow) }
            // Начинаем с той строки, что звучит сейчас.
            val current = lyricsNow.synced?.let { s -> s.getOrNull(lyricsNow.lineAt(position))?.text?.trim()?.let { t -> lines.indexOf(t) } } ?: 0
            PosterScreen(vm, track, lines, current.coerceAtLeast(0), onClose = { posterOpen = false })
        }
    }
}

/** Строки для постера: из синхронного текста или из обычного, без пустых и повторов подряд. */
internal fun posterLines(l: io.github.glugchik.listentogether.sources.Lyrics): List<String> {
    val raw = l.synced?.map { it.text } ?: l.plain?.lines().orEmpty()
    return raw.map { it.trim() }.filter { it.isNotEmpty() }.fold(mutableListOf<String>()) { acc, s ->
        if (acc.lastOrNull() != s) acc.add(s); acc
    }.take(300)
}

/**
 * Строку подсвечиваем чуть раньше, чем её начинают петь: глазу нужно мгновение, чтобы её прочитать,
 * иначе кажется, что текст отстаёт (так делают и большие плееры).
 */
private const val LYRICS_LEAD_MS = 350L

@Composable
private fun Center(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        content()
    }
}

@Composable
private fun SyncedLyrics(
    lines: List<io.github.glugchik.listentogether.sources.LyricLine>,
    current: Int,
    canControl: Boolean,
    onSeekTo: (Long) -> Unit,
) {
    val listState = rememberLazyListState()
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Текущая строка — примерно на трети высоты экрана, как в больших плеерах.
        LaunchedEffect(current) {
            // отступ сверху уже равен трети экрана — строка встаёт сразу под ним
            if (current >= 0) listState.animateScrollToItem(current)
        }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = maxHeight / 3, bottom = maxHeight / 2),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(lines) { i, line ->
                val color by animateColorAsState(
                    when {
                        i == current -> scheme.onSurface
                        i < current -> scheme.onSurface.copy(alpha = 0.55f)
                        else -> scheme.onSurface.copy(alpha = 0.32f)
                    },
                    tween(120),
                    label = "line",
                )
                Text(
                    line.text.ifBlank { "♪" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            // Нажали строку — перемотать на неё (если можно управлять плеером).
                            if (canControl) Modifier.clickable { onSeekTo(line.timeMs) } else Modifier,
                        )
                        .padding(vertical = 2.dp),
                )
            }
        }
    }
}
