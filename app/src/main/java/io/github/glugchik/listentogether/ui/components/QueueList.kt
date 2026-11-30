package io.github.glugchik.listentogether.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.room.QueueItem
import kotlin.math.roundToInt

/** Куда встанет трек, если его утащили на offsetPx пикселей (строки одинаковой высоты rowPx). */
internal fun dragTargetIndex(from: Int, offsetPx: Float, rowPx: Float, size: Int): Int =
    if (from < 0 || size == 0) -1 else (from + (offsetPx / rowPx).roundToInt()).coerceIn(0, size - 1)

/** Высота строки очереди: одинаковая у всех, чтобы просто считать, куда перетащили. */
private val ROW_HEIGHT = 72.dp

/**
 * Очередь: удержите палец на треке и тяните вверх или вниз, чтобы переставить.
 * Меню «⋮» — сыграть сейчас или удалить.
 */
@Composable
fun QueueList(
    queue: List<QueueItem>,
    addedByName: (QueueItem) -> String?,
    artworkFor: (QueueItem) -> String?,
    loader: ImageLoader,
    canEdit: Boolean,
    onMove: (itemId: String, toIndex: Int) -> Unit,
    onRemove: (itemId: String) -> Unit,
    onPlayNow: (itemId: String) -> Unit,
) {
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    val fromIndex = queue.indexOfFirst { it.id == draggingId }
    val targetIndex = dragTargetIndex(fromIndex, dragOffset, rowPx, queue.size)

    Column {
        queue.forEachIndexed { index, item ->
            val isDragged = item.id == draggingId
            // Остальные строки расступаются, освобождая место перетаскиваемой.
            val shift = when {
                fromIndex < 0 || isDragged -> 0f
                index in (fromIndex + 1)..targetIndex -> -rowPx
                index in targetIndex until fromIndex -> rowPx
                else -> 0f
            }
            val animatedShift by animateFloatAsState(shift, label = "shift")

            Box(
                Modifier
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) dragOffset else animatedShift }
                    .then(
                        if (canEdit) {
                            Modifier.pointerInput(item.id, queue.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { draggingId = item.id; dragOffset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                    },
                                    onDragEnd = {
                                        val from = queue.indexOfFirst { it.id == draggingId }
                                        val to = dragTargetIndex(from, dragOffset, rowPx, queue.size)
                                        if (from >= 0 && to != from) onMove(item.id, to)
                                        draggingId = null
                                        dragOffset = 0f
                                    },
                                    onDragCancel = { draggingId = null; dragOffset = 0f },
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                QueueRow(
                    position = index + 1,
                    item = item,
                    addedBy = addedByName(item),
                    artworkUrl = artworkFor(item),
                    loader = loader,
                    lifted = isDragged,
                    canEdit = canEdit,
                    onRemove = { onRemove(item.id) },
                    onPlayNow = { onPlayNow(item.id) },
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    position: Int,
    item: QueueItem,
    addedBy: String?,
    artworkUrl: String?,
    loader: ImageLoader,
    lifted: Boolean,
    canEdit: Boolean,
    onRemove: () -> Unit,
    onPlayNow: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val elevation = if (lifted) 12.dp else 0.dp
    Surface(
        color = if (lifted) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .shadow(elevation, RoundedCornerShape(16.dp)),
    ) {
        // Нажатие — сыграть сейчас (как в стримингах); удержание — перетащить.
        Row(
            Modifier.fillMaxSize().clickable(enabled = canEdit, onClick = onPlayNow).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$position",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            ArtworkImage(artworkUrl, loader, size = 52.dp, corner = 10.dp)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(item.artist, addedBy?.let { "добавил(а) $it" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canEdit) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more), contentDescription = "Действия с треком")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Сыграть сейчас") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp)) },
                            onClick = { menu = false; onPlayNow() },
                        )
                        DropdownMenuItem(
                            text = { Text("Убрать из очереди") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp)) },
                            onClick = { menu = false; onRemove() },
                        )
                    }
                }
            }
        }
    }
}
