package io.github.glugchik.listentogether.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.library.Stats
import io.github.glugchik.listentogether.library.StatsPeriod
import io.github.glugchik.listentogether.library.StatsSummary
import io.github.glugchik.listentogether.ui.components.ArtworkImage

/** «Итоги»: сколько слушали, любимые песни и исполнители. Всё считается на телефоне. */
@Composable
fun StatsScreen(vm: RoomViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val scheme = MaterialTheme.colorScheme
    val data by vm.statsData.collectAsStateWithLifecycle()
    var periodIndex by rememberSaveable { mutableStateOf(0) }
    val period = StatsPeriod.entries[periodIndex]
    val summary = remember(data, period) { vm.statsSummary(period) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_arrow_back), "Назад") }
                Text("Итоги", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (data.days.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Сбросить") }
            }
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        StatsPeriod.entries.forEachIndexed { i, p ->
                            SegmentedButton(
                                selected = i == periodIndex,
                                onClick = { periodIndex = i },
                                shape = SegmentedButtonDefaults.itemShape(i, StatsPeriod.entries.size),
                                label = { Text(p.title, maxLines = 1) },
                                icon = {},
                            )
                        }
                    }
                }
                if (summary.totalMs == 0L) {
                    item {
                        Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(painterResource(R.drawable.ic_bar_chart), null, Modifier.size(32.dp), tint = scheme.primary)
                                Text("Пока пусто", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "Слушайте музыку — здесь появятся минуты, любимые песни и исполнители. " +
                                        "Песня засчитывается, когда проиграла 30 секунд. Всё хранится только на этом телефоне.",
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    item { Headline(summary) }
                    item { Chart(summary) }
                    item {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf("Песни", "Исполнители").forEachIndexed { i, label ->
                                SegmentedButton(
                                    selected = i == tab,
                                    onClick = { tab = i },
                                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                                    label = { Text(label) },
                                    icon = {},
                                )
                            }
                        }
                    }
                    if (tab == 0) {
                        val tracks = summary.topTracks.map { it.track }
                        itemsIndexed(summary.topTracks, key = { _, t -> "t" + t.track.trackId }) { i, t ->
                            RankRow(
                                rank = i + 1,
                                artwork = t.track.artworkUrl ?: vm.artworkFor(t.track.trackId),
                                vm = vm,
                                title = t.track.title,
                                subtitle = listOfNotNull(t.track.artist, playsText(t.plays)).joinToString(" · "),
                                onClick = { vm.playFromList(tracks, i, "Итоги: ${period.title.lowercase()}") },
                            )
                        }
                    } else {
                        itemsIndexed(summary.topArtists, key = { _, a -> "a" + a.name }) { i, a ->
                            RankRow(
                                rank = i + 1,
                                artwork = a.topTrack.artworkUrl ?: vm.artworkFor(a.topTrack.trackId),
                                vm = vm,
                                title = a.name,
                                subtitle = "${minutesText(a.ms)} · ${playsText(a.plays)}",
                                onClick = { vm.openArtistOf(a.topTrack.trackId, a.name) ; onClose() },
                            )
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Сбросить итоги?") },
            text = { Text("Вся статистика прослушиваний удалится с телефона. Вернуть её будет нельзя. Любимые, история и плейлисты останутся.") },
            confirmButton = { TextButton(onClick = { vm.clearStats(); confirmClear = false }) { Text("Сбросить") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Headline(s: StatsSummary) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.primaryContainer, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                Text(minutesText(s.totalMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = scheme.onPrimaryContainer)
                Text("музыки — ${s.period.title.lowercase()}", color = scheme.onPrimaryContainer.copy(alpha = 0.75f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Fact("${s.plays}", "раз включали", Modifier.weight(1f))
                Fact("${s.uniqueTracks}", "песен", Modifier.weight(1f))
                Fact("${s.uniqueArtists}", "артистов", Modifier.weight(1f))
            }
            val extras = listOfNotNull(
                s.topArtists.firstOrNull()?.let { "Главный исполнитель — ${it.name}" },
                s.bestDay?.let { "Самый музыкальный день — ${Stats.dateText(it.first)} (${minutesText(it.second)})" },
                s.streak.takeIf { it >= 2 }?.let { "Слушаете $it ${daysWord(it)} подряд" },
            )
            extras.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer) }
        }
    }
}

@Composable
private fun Fact(value: String, label: String, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.onPrimaryContainer.copy(alpha = 0.08f), shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = scheme.onPrimaryContainer, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onPrimaryContainer.copy(alpha = 0.75f), maxLines = 2)
        }
    }
}

@Composable
private fun Chart(s: StatsSummary) {
    val scheme = MaterialTheme.colorScheme
    val max = (s.chart.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
    val grow by animateFloatAsState(1f, tween(600), label = "chart")
    Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                when (s.period) { StatsPeriod.WEEK, StatsPeriod.MONTH -> "Минуты по дням"; else -> "Минуты по месяцам" },
                style = MaterialTheme.typography.titleSmall, color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            val bar = scheme.primary
            val empty = scheme.onSurface.copy(alpha = 0.08f)
            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val n = s.chart.size.coerceAtLeast(1)
                val gap = if (n > 14) 3.dp.toPx() else 8.dp.toPx()
                val w = (size.width - gap * (n - 1)) / n
                s.chart.forEachIndexed { i, (_, ms) ->
                    val h = if (ms == 0L) 4.dp.toPx() else (size.height * ms / max * grow).coerceAtLeast(6.dp.toPx())
                    drawRoundRect(
                        color = if (ms == 0L) empty else bar,
                        topLeft = Offset(i * (w + gap), size.height - h),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(w.coerceAtMost(12.dp.toPx()) / 2),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            // Подписи: для недели — все дни, для остального — несколько штук, чтобы не слипались.
            val step = when { s.chart.size <= 12 -> 1; else -> (s.chart.size + 5) / 6 }
            Row(Modifier.fillMaxWidth()) {
                s.chart.forEachIndexed { i, (label, _) ->
                    Text(
                        if (i % step == 0 || i == s.chart.lastIndex && step == 1) label else "",
                        style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                        maxLines = 1, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RankRow(rank: Int, artwork: String?, vm: RoomViewModel, title: String, subtitle: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$rank", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (rank <= 3) scheme.primary else scheme.onSurfaceVariant, modifier = Modifier.width(36.dp),
        )
        ArtworkImage(artwork, vm.imageLoader, size = 52.dp, corner = 12.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            // Только как обычный текст.
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun minutesText(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 60 -> "$min мин"
        else -> "${min / 60} ч ${min % 60} мин"
    }
}

internal fun playsText(n: Int): String = "$n " + when {
    n % 10 == 1 && n % 100 != 11 -> "раз"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "раза"
    else -> "раз"
}

private fun daysWord(n: Int): String = when {
    n % 10 == 1 && n % 100 != 11 -> "день"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "дня"
    else -> "дней"
}
