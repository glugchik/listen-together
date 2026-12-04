package io.github.glugchik.listentogether.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
private val ROW_HEIGHT = 68.dp
private val ROW_GAP = 6.dp

/**
 * Очередь: тяните за ≡ (или удержите строку), чтобы переставить; смахните влево — убрать;
 * нажмите — сыграть сейчас.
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
    val rowPx = with(LocalDensity.current) { (ROW_HEIGHT + ROW_GAP).toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentQueue by rememberUpdatedState(queue)

    val fromIndex = queue.indexOfFirst { it.id == draggingId }
    val targetIndex = dragTargetIndex(fromIndex, dragOffset, rowPx, queue.size)

    fun endDrag() {
        val id = draggingId
        val from = currentQueue.indexOfFirst { it.id == id }
        val to = dragTargetIndex(from, dragOffset, rowPx, currentQueue.size)
        if (id != null && from >= 0 && to != from) onMove(id, to)
        draggingId = null
        dragOffset = 0f
    }

    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        queue.forEachIndexed { index, item ->
            // key: у каждой песни своё состояние смахивания, даже когда соседние убрали
            key(item.id) {
                val isDragged = item.id == draggingId
                // Остальные строки расступаются, освобождая место перетаскиваемой.
                val shift = when {
                    fromIndex < 0 || isDragged -> 0f
                    index in (fromIndex + 1)..targetIndex -> -rowPx
                    index in targetIndex until fromIndex -> rowPx
                    else -> 0f
                }
                val animatedShift by animateFloatAsState(shift, label = "shift")
                val dragModifier = Modifier.pointerInput(item.id) {
                    detectDragGestures(
                        onDragStart = { draggingId = item.id; dragOffset = 0f },
                        onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                        onDragEnd = { endDrag() },
                        onDragCancel = { draggingId = null; dragOffset = 0f },
                    )
                }
                val longPressDrag = Modifier.pointerInput(item.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { draggingId = item.id; dragOffset = 0f },
                        onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                        onDragEnd = { endDrag() },
                        onDragCancel = { draggingId = null; dragOffset = 0f },
                    )
                }
                Box(
                    Modifier
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) dragOffset else animatedShift }
                        .then(if (canEdit) longPressDrag else Modifier),
                ) {
                    if (canEdit) {
                        SwipeToRemove(onRemove = { onRemove(item.id) }) {
                            QueueRow(index + 1, item, addedByName(item), artworkFor(item), loader, isDragged, canEdit, dragModifier) { onPlayNow(item.id) }
                        }
                    } else {
                        QueueRow(index + 1, item, addedByName(item), artworkFor(item), loader, false, false, Modifier) {}
                    }
                }
            }
        }
    }
}

/** Смахнуть строку влево — убрать из очереди (под строкой виден значок корзины). */
@Composable
private fun SwipeToRemove(onRemove: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onRemove() },
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(painterResource(R.drawable.ic_delete), "Убрать", tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
    ) { content() }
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
    handleModifier: Modifier,
    onPlayNow: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (lifted) scheme.surfaceContainerHighest else scheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .shadow(if (lifted) 12.dp else 0.dp, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.fillMaxSize().clickable(enabled = canEdit, onClickLabel = "Сыграть сейчас", onClick = onPlayNow).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$position",
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            ArtworkImage(artworkUrl, loader, size = 48.dp, corner = 10.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                // Только как обычный текст.
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(item.artist, addedBy?.let { "добавил(а) $it" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canEdit) {
                // Ручка: за неё можно тянуть сразу, без долгого нажатия.
                Box(Modifier.size(52.dp).then(handleModifier), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_drag_handle), "Перетащить", tint = scheme.onSurfaceVariant)
                }
            }
        }
    }
}
