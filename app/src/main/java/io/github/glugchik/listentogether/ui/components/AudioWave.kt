package io.github.glugchik.listentogether.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.player.DemoWaveSource
import io.github.glugchik.listentogether.player.WaveSource
import io.github.glugchik.listentogether.room.QueueItem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Вид волны в плеере. */
enum class WaveStyle(val title: String, val hint: String) {
    ZIGZAG("Зигзаг", "Острые зубцы по громкости"),
    OSCILLOSCOPE("Осциллограф", "Настоящая форма звука"),
    BARS("Столбики", "Как эквалайзер"),
    MIRROR("Зеркало", "Плавная залитая волна"),
}

/** Что сейчас играет — чтобы в любом списке показать волны у этой песни. */
data class NowPlayingInfo(val current: QueueItem? = null, val playing: Boolean = false, val levels: WaveSource? = null) {
    fun isTrack(trackId: String) = current?.trackId == trackId
    /** У результатов поиска ещё нет id трека — узнаём песню по названию и исполнителю. */
    fun isTrack(title: String, artist: String?) =
        current != null && current.title == title.take(200) && current.artist == artist?.take(100)
}

val LocalNowPlaying = compositionLocalOf { NowPlayingInfo() }

private const val SCOPE_POINTS = 120
private const val TRAIL = 3

/**
 * Сглаживает данные для рисования: быстро растёт, плавно опадает,
 * и подстраивается под общую громкость песни, чтобы и тихая музыка «жила».
 */
private class WaveState(n: Int) {
    val raw = FloatArray(n)
    val shown = FloatArray(n)
    var loudest = 0.3f
    var average = 0.15f

    // осциллограф: свежая форма (сглаженная) и несколько прошлых — для «следа»
    val scope = Array(TRAIL) { FloatArray(SCOPE_POINTS) }
    val scopeShown = FloatArray(SCOPE_POINTS)
    var scopePeak = 0.2f
    /** Делим на 0.7 пика: редкие всплески упираются в край, а обычная музыка занимает почти всю высоту. */
    val scopeGain get() = 1f / (scopePeak * 0.7f)

    fun update(source: WaveSource?, withScope: Boolean) {
        if (source != null) source.levels(raw) else raw.fill(0f)
        val top = raw.max()
        loudest = max(0.22f, max(top, loudest * 0.995f))
        if (top > 0f) average += (raw.average().toFloat() - average) * 0.02f
        // «Пол» чуть ниже средней громкости: удары торчат, а ровный фон — низкий (иначе громкий трек — сплошная пила).
        val floor = (average * 0.55f).coerceAtMost(loudest * 0.7f)
        for (i in raw.indices) {
            val norm = ((raw[i] - floor) / (loudest - floor)).coerceIn(0f, 1f)
            val target = if (raw[i] > 0f) 0.06f + 0.94f * norm.pow(1.35f) else 0f
            val k = if (target > shown[i]) 0.55f else 0.18f
            shown[i] += (target - shown[i]) * k
        }
        if (!withScope) return
        for (b in 0 until TRAIL) {
            if (source == null || !source.scope(scope[b], b)) scope[b].fill(0f)
        }
        var peak = 0f
        for (v in scope[0]) peak = max(peak, abs(v))
        scopePeak = max(0.06f, max(peak, scopePeak * 0.975f))
        for (i in scopeShown.indices) scopeShown[i] += (scope[0][i] * scopeGain - scopeShown[i]) * 0.6f
    }
}

/** К краям — тише (0 на краях, 1 в центре). */
// coerceAtLeast: из-за округления sin(π) бывает крошечным отрицательным, а степень от него — NaN (контур не рисуется)
internal fun edge(i: Int, n: Int) = sin(PI * i / (n - 1)).coerceAtLeast(0.0).pow(0.7).toFloat()

/** Чуть разная высота соседних зубцов — чтобы волна выглядела живой, а не «пилой». */
private fun jitter(i: Int): Float {
    val h = sin(i * 12.9898) * 43758.5453
    return (0.45 + 0.55 * (h - floor(h))).toFloat()
}

/**
 * Волна в такт музыке: [style] — как рисовать, [source] — настоящий звук или пример.
 * Цвета — от обложки (через тему), с мягким свечением.
 */
@Composable
fun AudioWave(
    source: WaveSource?,
    playing: Boolean,
    style: WaveStyle,
    modifier: Modifier = Modifier,
    start: Color = MaterialTheme.colorScheme.primary,
    end: Color = MaterialTheme.colorScheme.tertiary,
) {
    val points = when (style) {
        WaveStyle.ZIGZAG -> 72
        WaveStyle.BARS -> 36
        WaveStyle.MIRROR -> 48
        WaveStyle.OSCILLOSCOPE -> 8
    }
    val state = remember(style) { WaveState(points) }
    val frame = remember { mutableLongStateOf(0L) }
    val alive by animateFloatAsState(if (playing) 1f else 0f, tween(700), label = "wave")
    LaunchedEffect(source, style) {
        while (true) withFrameNanos { t -> state.update(source, style == WaveStyle.OSCILLOSCOPE); frame.longValue = t }
    }
    // Время кадра читаем здесь, а не внутри рисования: в release-сборке (R8) иначе картинка не обновлялась.
    val t = frame.longValue / 1_000_000_000.0
    Canvas(modifier) {
        val brush = Brush.horizontalGradient(listOf(start, end, start))
        when (style) {
            WaveStyle.ZIGZAG -> drawZigzag(state, alive, t, brush)
            WaveStyle.OSCILLOSCOPE -> drawScope(state, alive, t, brush)
            WaveStyle.BARS -> drawBars(state, alive, t, brush)
            WaveStyle.MIRROR -> drawMirror(state, alive, t, start, end)
        }
    }
}

private fun DrawScope.axis(brush: Brush) {
    val cy = size.height / 2
    drawLine(brush, Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.dp.toPx(), alpha = 0.3f)
}

private fun DrawScope.glowLine(path: Path, brush: Brush, width: Float = 2.2f, alpha: Float = 1f) {
    drawPath(path, brush, alpha = 0.22f * alpha, style = Stroke(width = (width * 3.2f).dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
    drawPath(path, brush, alpha = alpha, style = Stroke(width = width.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
}

/** Зигзаг: зубцы вверх-вниз, высота — громкость. */
private fun DrawScope.drawZigzag(s: WaveState, alive: Float, t: Double, brush: Brush) {
    val n = s.shown.size
    val cy = size.height / 2
    val half = size.height / 2 * 0.92f
    val step = size.width / (n - 1)
    axis(brush)
    val path = Path()
    for (i in 0 until n) {
        val idle = (0.05 * (1 - alive) * sin(t * 2.4 + i * 0.55)).toFloat() // на паузе — «дыхание»
        val a = (s.shown[i] * jitter(i) * alive + idle) * edge(i, n)
        val y = cy - (if (i % 2 == 0) 1f else -1f) * a * half
        if (i == 0) path.moveTo(i * step, y) else path.lineTo(i * step, y)
    }
    glowLine(path, brush)
}

/** Осциллограф: плавная линия по настоящим отсчётам звука и бледный след прошлых кадров. */
private fun DrawScope.drawScope(s: WaveState, alive: Float, t: Double, brush: Brush) {
    val cy = size.height / 2
    val half = size.height / 2 * 0.9f
    val n = SCOPE_POINTS
    val step = size.width / (n - 1)
    axis(brush)
    fun curve(values: (Int) -> Float): Path {
        val path = Path()
        var px = 0f
        var py = cy
        for (i in 0 until n) {
            val x = i * step
            val y = cy - values(i).coerceIn(-1.2f, 1.2f) * half * edge(i, n)
            if (i == 0) path.moveTo(x, y) else path.quadraticTo(px, py, (px + x) / 2, (py + y) / 2)
            px = x; py = y
        }
        path.lineTo(px, py)
        return path
    }
    // след: чем старше кадр, тем бледнее
    for (b in TRAIL - 1 downTo 1) {
        val old = s.scope[b]
        glowLine(curve { old[it] * s.scopeGain * alive }, brush, width = 1.4f, alpha = 0.32f / b)
    }
    glowLine(curve { s.scopeShown[it] * alive + (0.04 * (1 - alive) * sin(t * 3 + it * 0.12)).toFloat() }, brush, width = 2.4f)
}

/** Столбики: зеркальные полоски от центра, как эквалайзер. */
private fun DrawScope.drawBars(s: WaveState, alive: Float, t: Double, brush: Brush) {
    val n = s.shown.size
    val gap = size.width / n * 0.38f
    val w = size.width / n - gap
    val cy = size.height / 2
    for (i in 0 until n) {
        val idle = (0.06 + 0.03 * sin(t * 2 + i * 0.5)).toFloat() * (1 - alive)
        val a = ((0.08f + 0.92f * s.shown[i] * jitter(i)) * alive + idle) * (0.35f + 0.65f * edge(i, n))
        val h = max(w, a * size.height * 0.95f)
        drawRoundRect(
            brush,
            topLeft = Offset(i * (w + gap) + gap / 2, cy - h / 2),
            size = Size(w, h),
            cornerRadius = CornerRadius(w / 2, w / 2),
        )
    }
}

/** Зеркало: плавная огибающая сверху и снизу, внутри — полупрозрачная заливка. */
private fun DrawScope.drawMirror(s: WaveState, alive: Float, t: Double, start: Color, end: Color) {
    val n = s.shown.size
    val cy = size.height / 2
    val half = size.height / 2 * 0.92f
    val step = size.width / (n - 1)
    val amp = FloatArray(n) { i ->
        val idle = (0.05 + 0.03 * sin(t * 2.2 + i * 0.35)).toFloat() * (1 - alive)
        ((0.04f + 0.96f * s.shown[i]) * alive + idle) * edge(i, n) * half
    }
    val xs = FloatArray(n) { it * step }
    val top = FloatArray(n) { cy - amp[it] }
    val bottom = FloatArray(n) { cy + amp[it] }
    val brush = Brush.horizontalGradient(listOf(start, end, start))
    // заливка: верхняя огибающая слева направо, нижняя — обратно
    val fill = Path()
    smoothThrough(fill, xs, top, forward = true, connect = false)
    smoothThrough(fill, xs, bottom, forward = false, connect = true)
    fill.close()
    drawPath(fill, Brush.verticalGradient(listOf(start.copy(alpha = 0.75f), end.copy(alpha = 0.3f), start.copy(alpha = 0.75f))))
    glowLine(Path().also { smoothThrough(it, xs, top, forward = true, connect = false) }, brush, width = 1.8f)
    glowLine(Path().also { smoothThrough(it, xs, bottom, forward = true, connect = false) }, brush, width = 1.8f)
}

/** Плавная линия через точки (xs[i], ys[i]); connect — продолжить текущий контур, а не начать новый. */
private fun smoothThrough(path: Path, xs: FloatArray, ys: FloatArray, forward: Boolean, connect: Boolean) {
    val n = xs.size
    var px = 0f
    var py = 0f
    for (k in 0 until n) {
        val i = if (forward) k else n - 1 - k
        val x = xs[i]
        val y = ys[i]
        when {
            k == 0 && connect -> path.lineTo(x, y)
            k == 0 -> path.moveTo(x, y)
            else -> path.quadraticTo(px, py, (px + x) / 2, (py + y) / 2)
        }
        px = x
        py = y
    }
    path.lineTo(px, py)
}

/**
 * Выбор вида волны: у каждого варианта — живой пример (анимация на «пример-музыке»).
 * Свич сверху включает и выключает волну в плеере.
 */
@Composable
fun WaveStylePicker(
    enabled: Boolean,
    selected: WaveStyle,
    onEnabledChange: (Boolean) -> Unit,
    onSelect: (WaveStyle) -> Unit,
) {
    val demo = remember { DemoWaveSource() }
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Волна в плеере", style = MaterialTheme.typography.titleSmall)
                Text("Двигается в такт музыке", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            androidx.compose.material3.Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        WaveStyle.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { style ->
                    val isSel = style == selected
                    Surface(
                        onClick = { onSelect(style); if (!enabled) onEnabledChange(true) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSel) scheme.secondaryContainer else scheme.surfaceContainerHigh,
                        border = if (isSel && enabled) BorderStroke(2.dp, scheme.primary) else null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Box(Modifier.fillMaxWidth().height(52.dp).background(scheme.surface.copy(alpha = 0.5f), RoundedCornerShape(10.dp))) {
                                // пример всегда «играет», чтобы было видно, как выглядит волна
                                AudioWave(demo, playing = true, style = style, modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp))
                            }
                            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(style.title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                if (isSel && enabled) Icon(painterResource(R.drawable.ic_verified), null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                            }
                            Text(style.hint, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

/** Маленькие «прыгающие» полоски поверх обложки песни, которая сейчас играет. */
@Composable
fun NowPlayingBars(levels: WaveSource?, playing: Boolean, modifier: Modifier = Modifier, color: Color = Color.White) {
    val state = remember { WaveState(16) }
    val frame = remember { mutableLongStateOf(0L) }
    val alive by animateFloatAsState(if (playing) 1f else 0f, tween(500), label = "bars")
    LaunchedEffect(levels) {
        while (true) withFrameNanos { t -> state.update(levels, withScope = false); frame.longValue = t }
    }
    val t = frame.longValue / 1_000_000_000.0 // см. AudioWave: читаем вне рисования
    Box(modifier.background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize(0.5f)) {
            val bars = 4
            val gap = size.width * 0.12f
            val w = (size.width - gap * (bars - 1)) / bars
            for (b in 0 until bars) {
                // каждая полоска берёт громкость с небольшим сдвигом — так они прыгают вразнобой
                val v = state.shown[state.shown.lastIndex - b * 3]
                val idle = (0.18 + 0.08 * sin(t * 3 + b)).toFloat()
                val h = size.height * (idle * (1 - alive) + (0.2f + 0.8f * v) * alive).coerceIn(0.12f, 1f)
                drawRoundRect(
                    color,
                    topLeft = Offset(b * (w + gap), size.height - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(w / 2, w / 2),
                )
            }
        }
    }
}
