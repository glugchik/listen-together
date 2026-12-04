package io.github.glugchik.listentogether.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.player.RepeatMode
import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.room.RoomState
import io.github.glugchik.listentogether.ui.components.ArtworkImage
import io.github.glugchik.listentogether.ui.components.QueueList

/** Сколько песен «из списка» видно сразу; остальные — по кнопке «Показать все». */
private const val CONTEXT_PREVIEW = 15

/**
 * Очередь на весь экран (открывается из плеера): что играет, что дальше, и всё управление очередью.
 * Одному — «Далее в очереди» (добавленное вами) и «Далее из: …» (продолжение списка). В комнате — общая очередь.
 */
@Composable
fun QueueScreen(
    vm: RoomViewModel,
    state: RoomState?,
    inRoom: Boolean,
    canControl: Boolean,
    onClose: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val extras by vm.extras.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    var showAll by rememberSaveable { mutableStateOf(false) }
    val nickOf: (String) -> String? = { id ->
        if (!inRoom) null else state?.members?.firstOrNull { it.id == id }?.nick ?: "кто-то ушедший"
    }
    val list: @Composable (List<QueueItem>) -> Unit = { items ->
        QueueList(
            queue = items,
            addedByName = { nickOf(it.addedBy) },
            artworkFor = { vm.artworkFor(it.trackId) },
            loader = vm.imageLoader,
            canEdit = canControl,
            onMove = vm::moveInQueue,
            onRemove = vm::removeFromQueue,
            onPlayNow = vm::playNow,
        )
    }

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        Column(Modifier.safeDrawingPadding().fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(56.dp)) {
                    Icon(painterResource(R.drawable.ic_expand_more), "Закрыть очередь", Modifier.size(30.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Очередь", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        if (inRoom) "Комната ${state?.code.orEmpty()} · общая для всех" else extras.contextName ?: "Для себя",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val cur = state?.current
                if (cur != null) {
                    SectionTitle("Сейчас играет")
                    Surface(color = scheme.secondaryContainer, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            ArtworkImage(vm.artworkFor(cur.trackId), vm.imageLoader, size = 56.dp, corner = 12.dp, nowPlaying = true)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(cur.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(cur.artist, nickOf(cur.addedBy)?.let { "добавил(а) $it" }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                val queue = state?.queue.orEmpty()
                when {
                    queue.isEmpty() -> {
                        SectionTitle("Далее")
                        Text("Дальше пока ничего нет", color = scheme.onSurfaceVariant)
                        FilledTonalButton(onClick = { onClose(); onOpenSearch() }) { Text("Найти музыку") }
                    }
                    !inRoom -> {
                        val manual = queue.take(extras.manualCount)
                        val fromContext = queue.drop(extras.manualCount)
                        if (manual.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle("Далее в очереди · ${manual.size}", Modifier.weight(1f))
                                TextButton(onClick = vm::clearManualQueue) { Text("Очистить") }
                            }
                            list(manual)
                        }
                        if (fromContext.isNotEmpty()) {
                            SectionTitle("Далее из: ${extras.contextName ?: "списка"} · ${fromContext.size}")
                            list(if (showAll) fromContext else fromContext.take(CONTEXT_PREVIEW))
                            if (fromContext.size > CONTEXT_PREVIEW) {
                                TextButton(onClick = { showAll = !showAll }) {
                                    Text(if (showAll) "Свернуть" else "Показать все (${fromContext.size})")
                                }
                            }
                        }
                    }
                    else -> {
                        SectionTitle("Далее · ${queue.size}")
                        list(queue)
                    }
                }
                if (canControl && queue.isNotEmpty()) {
                    Text(
                        "Тяните за ≡, чтобы переставить · смахните влево, чтобы убрать",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                if (!canControl) {
                    Text("Менять очередь может только хост", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
            }

            // Одному: перемешивание, повтор и автопродолжение — всегда под рукой внизу.
            if (!inRoom) {
                val autoplay by vm.autoplay.collectAsStateWithLifecycle()
                Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = extras.shuffle,
                                onClick = vm::toggleShuffle,
                                label = { Text("Перемешать") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_shuffle), null, Modifier.size(18.dp)) },
                            )
                            FilterChip(
                                selected = extras.repeat != RepeatMode.OFF,
                                onClick = vm::cycleRepeat,
                                label = {
                                    Text(
                                        when (extras.repeat) {
                                            RepeatMode.OFF -> "Повтор"
                                            RepeatMode.ALL -> "Повтор списка"
                                            RepeatMode.ONE -> "Повтор песни"
                                        },
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painterResource(if (extras.repeat == RepeatMode.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                                        null,
                                        Modifier.size(18.dp),
                                    )
                                },
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Автопродолжение", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Похожие песни, когда очередь кончится",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = autoplay, onCheckedChange = vm::setAutoplay)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
