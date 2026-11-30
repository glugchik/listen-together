package io.github.glugchik.listentogether.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Ползунок позиции трека: пройденная часть — волна (шевелится, пока играет),
 * оставшаяся — прямая линия. Можно тянуть или нажать в нужное место.
 *
 * @param fraction где сейчас трек, от 0 до 1
 * @param onSeek вызывается, когда палец отпущен: новая позиция от 0 до 1
 */
@Composable
fun WavySeekBar(
    fraction: Float,
    playing: Boolean,
    color: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragFraction: (Float?) -> Unit = {},
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val shown = (if (dragging) dragValue else fraction).coerceIn(0f, 1f)

    // Волна затихает на паузе и при перетаскивании.
    val amplitude by animateFloatAsState(if (playing && !dragging) 1f else 0f, tween(400), label = "amp")
    val phase by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )

    Canvas(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onSeek((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragValue = (offset.x / size.width).coerceIn(0f, 1f)
                        onDragFraction(dragValue)
                    },
                    onDragEnd = {
                        dragging = false
                        onDragFraction(null)
                        onSeek(dragValue)
                    },
                    onDragCancel = {
                        dragging = false
                        onDragFraction(null)
                    },
                    onHorizontalDrag = { change, delta ->
                        change.consume()
                        dragValue = (dragValue + delta / size.width).coerceIn(0f, 1f)
                        onDragFraction(dragValue)
                    },
                )
            },
    ) {
        val midY = size.height / 2
        val stroke = 4.dp.toPx()
        val thumbX = size.width * shown
        val gap = 6.dp.toPx()

        // Оставшаяся часть — прямая полупрозрачная линия.
        if (thumbX + gap < size.width) {
            drawLine(
                color = color.copy(alpha = 0.3f),
                start = Offset(thumbX + gap, midY),
                end = Offset(size.width, midY),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }

        // Пройденная часть — волна.
        val end = (thumbX - gap).coerceAtLeast(0f)
        if (end > 0f) {
            val wave = Path()
            val amp = 3.dp.toPx() * amplitude
            val wavelength = 30.dp.toPx()
            var x = 0f
            wave.moveTo(0f, midY + amp * sin(phase))
            while (x < end) {
                x = (x + 2f).coerceAtMost(end)
                wave.lineTo(x, midY + amp * sin(2 * PI.toFloat() * x / wavelength + phase))
            }
            drawPath(wave, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
        }

        // Бегунок — вертикальная «таблетка».
        val thumbW = 5.dp.toPx()
        val thumbH = (if (dragging) 26.dp else 20.dp).toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(thumbX - thumbW / 2, midY - thumbH / 2),
            size = Size(thumbW, thumbH),
            cornerRadius = CornerRadius(thumbW / 2),
        )
    }
}
