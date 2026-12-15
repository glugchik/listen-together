package io.github.glugchik.listentogether.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import io.github.glugchik.listentogether.R
import io.github.glugchik.listentogether.player.LocalExtras
import io.github.glugchik.listentogether.player.RepeatMode
import io.github.glugchik.listentogether.player.SyncPlayer
import io.github.glugchik.listentogether.room.QueueItem
import io.github.glugchik.listentogether.sources.Artwork

/** Обложка с запасным значком ноты. Картинки — только с разрешённых серверов. */
@Composable
fun ArtworkImage(
    url: String?,
    loader: ImageLoader,
    size: Dp?,
    corner: Dp,
    modifier: Modifier = Modifier,
    /** Эта песня сейчас играет — поверх обложки прыгают полоски в такт музыке. */
    nowPlaying: Boolean = false,
    /** Квадрат, вписанный в отведённое место (а не на всю ширину) — чтобы обложка не выталкивала остальное. */
    fitInside: Boolean = false,
) {
    val safe = Artwork.safe(url)
    val scheme = MaterialTheme.colorScheme
    val base = when {
        size != null -> modifier.size(size)
        fitInside -> modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)
        else -> modifier.fillMaxWidth().aspectRatio(1f)
    }
        .clip(RoundedCornerShape(corner))
        .background(scheme.surfaceContainerHighest)
    // Пока картинка грузится — мягко «дышащая» заглушка вместо пустого квадрата.
    var state by remember(safe) { mutableStateOf(if (safe == null) ArtState.NONE else ArtState.LOADING) }
    Box(base, contentAlignment = Alignment.Center) {
        if (state == ArtState.LOADING) {
            val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "artPulse")
            val a by pulse.animateFloat(
                0.35f, 0.75f,
                androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse),
                label = "artAlpha",
            )
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.background(scheme.surfaceContainerHigh))
        } else if (state != ArtState.LOADED) {
            Icon(
                painterResource(R.drawable.ic_music_note),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(0.4f),
            )
        }
        if (safe != null) {
            val scale = Artwork.cropScaleFor(safe)
            AsyncImage(
                model = safe,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { st ->
                    state = when (st) {
                        is coil3.compose.AsyncImagePainter.State.Success -> ArtState.LOADED
                        is coil3.compose.AsyncImagePainter.State.Error -> ArtState.NONE
                        else -> ArtState.LOADING
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleX = scale; scaleY = scale },
            )
        }
        if (nowPlaying) {
            val np = LocalNowPlaying.current
            NowPlayingBars(np.levels, np.playing, Modifier.fillMaxSize())
        }
    }
}

private enum class ArtState { NONE, LOADING, LOADED }

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** Мини-плеер внизу экрана. Нажатие раскрывает полный экран. */
@Composable
fun MiniPlayer(
    track: QueueItem,
    artworkUrl: String?,
    loader: ImageLoader,
    isPlaying: Boolean,
    positionMs: Long,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    onPrevious: () -> Unit = {},
) {
    // Жесты как в стримингах: вверх — открыть плеер, влево — следующая, вправо — предыдущая.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val swipePx = with(density) { 72.dp.toPx() }
    val upPx = with(density) { 40.dp.toPx() }
    var dx by remember { mutableStateOf(0f) }
    var dy by remember { mutableStateOf(0f) }
    val shownDx by animateFloatAsState(dx, label = "miniSwipe")
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 3.dp,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shownDx * 0.6f; alpha = 1f - (kotlin.math.abs(shownDx) / (swipePx * 4)).coerceIn(0f, 0.4f) }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { dx = 0f; dy = 0f },
                    onDrag = { change, amount -> change.consume(); dx += amount.x; dy += amount.y },
                    onDragEnd = {
                        val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy)
                        when {
                            !horizontal && dy < -upPx -> onExpand()
                            horizontal && dx < -swipePx -> { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onNext() }
                            horizontal && dx > swipePx -> { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onPrevious() }
                        }
                        dx = 0f; dy = 0f
                    },
                    onDragCancel = { dx = 0f; dy = 0f },
                )
            }
            .clickable(onClick = onExpand),
    ) {
        Column {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(artworkUrl, loader, size = 48.dp, corner = 12.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    track.artist?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                IconButton(onClick = onPrevious) {
                    Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Предыдущий трек")
                }
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (isPlaying) "Пауза" else "Играть",
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Следующий трек")
                }
            }
            val d = track.durationMs
            if (d != null && d > 0) {
                LinearProgressIndicator(
                    progress = { (positionMs.toFloat() / d).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(2.dp),
                    drawStopIndicator = {},
                )
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

/** Полноэкранный «Сейчас играет». */
@Composable
fun NowPlayingScreen(
    /** null — слушаете одни. */
    roomCode: String?,
    track: QueueItem,
    nextUp: QueueItem?,
    artworkUrl: String?,
    loader: ImageLoader,
    isPlaying: Boolean,
    stats: SyncPlayer.Stats,
    loading: Boolean,
    error: String?,
    canControl: Boolean,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenTogether: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit = {},
    /** Открыть страницу исполнителя (null — неизвестен). */
    onOpenArtist: (() -> Unit)?,
    /** Какой звук играет («Opus · 160 кбит/с»), если уже известно. */
    qualityLabel: String?,
    /** Одному: откуда играет, перемешивание, повтор. В комнате — null. */
    extras: LocalExtras?,
    onPrevious: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    showDebug: Boolean,
    onCollapse: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    /** Вид волны; null — волна выключена. */
    waveStyle: WaveStyle? = WaveStyle.ZIGZAG,
    onWaveClick: () -> Unit = {},
    /** Где сейчас играет звук (телефон, наушники, колонка). */
    output: io.github.glugchik.listentogether.player.OutputDevice? = null,
    onOpenOutputs: () -> Unit = {},
    /** Включён ли таймер сна (луна подсвечивается). */
    sleepActive: Boolean = false,
    onOpenSleep: () -> Unit = {},
    /** Включён ли эквалайзер (значок подсвечивается). */
    eqActive: Boolean = false,
    onOpenEq: () -> Unit = {},
    /** В комнате — отправить реакцию; одному — null (ряда реакций нет). */
    onReact: ((String) -> Unit)? = null,
) {
    BackHandler(onBack = onCollapse)
    val scheme = MaterialTheme.colorScheme
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    // Потянуть вниз за обложку или верх экрана — свернуть плеер (экран при этом слегка тускнеет).
    val collapsePx = with(androidx.compose.ui.platform.LocalDensity.current) { 120.dp.toPx() }
    var pull by remember { mutableStateOf(0f) }
    val collapseDrag = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { pull = 0f },
            onVerticalDrag = { change, d -> change.consume(); pull = (pull + d).coerceAtLeast(0f) },
            onDragEnd = { if (pull > collapsePx) onCollapse(); pull = 0f },
            onDragCancel = { pull = 0f },
        )
    }

    Box(
        Modifier
            .graphicsLayer { alpha = 1f - (pull / (collapsePx * 3)).coerceIn(0f, 0.35f) }
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.background, scheme.background))),
    ) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(collapseDrag, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCollapse) {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = "Свернуть")
                }
                IconButton(onClick = onOpenEq) {
                    Icon(
                        painterResource(R.drawable.ic_equalizer),
                        contentDescription = if (eqActive) "Эквалайзер включён" else "Эквалайзер",
                        tint = if (eqActive) scheme.primary else scheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (roomCode == null && extras?.contextName != null) "ИГРАЕТ ИЗ" else "СЕЙЧАС ИГРАЕТ",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        if (roomCode != null) "Комната $roomCode" else extras?.contextName ?: "Для себя",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Таймер сна: луна; когда включён — цветная.
                IconButton(onClick = onOpenSleep) {
                    Icon(
                        painterResource(R.drawable.ic_bedtime),
                        contentDescription = if (sleepActive) "Таймер сна включён" else "Таймер сна",
                        tint = if (sleepActive) scheme.primary else scheme.onSurfaceVariant,
                    )
                }
                // Где играет музыка (справа вверху): значок телефона, наушников или Bluetooth. Нажмите — выбрать.
                if (output != null) {
                    IconButton(onClick = onOpenOutputs) {
                        Icon(
                            painterResource(outputIcon(output.kind)),
                            contentDescription = "Где играет: ${output.name}",
                            tint = if (output.kind == io.github.glugchik.listentogether.player.OutputKind.PHONE) scheme.onSurfaceVariant else scheme.primary,
                        )
                    }
                } else {
                    Spacer(Modifier.width(48.dp))
                }
            }

            // Обложка занимает всё свободное место, но не больше квадрата на всю ширину —
            // так на любом экране помещаются и кнопки, и «Далее».
            // Обложка чуть «дышит»: на паузе становится меньше (масштаб, а не отступ — отрицательный отступ роняет приложение).
            val artScale by animateFloatAsState(if (isPlaying) 1f else 0.88f, spring(dampingRatio = 0.6f), label = "art")
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                ArtworkImage(
                    artworkUrl,
                    loader,
                    size = null,
                    corner = 28.dp,
                    fitInside = true,
                    modifier = Modifier
                        .then(collapseDrag)
                        .graphicsLayer { scaleX = artScale; scaleY = artScale }
                        .shadow(24.dp, RoundedCornerShape(28.dp)),
                )
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(),
                    )
                    track.artist?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onOpenArtist != null) Modifier.clickable(onClick = onOpenArtist) else Modifier,
                        )
                    }
                }
            }

            if (onReact != null) {
                Spacer(Modifier.height(10.dp))
                ReactionBar(onReact)
            }
            // Ряд действий: все пять помещаются на экране, без прокрутки вбок.
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ActionIcon(
                    icon = if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                    label = if (isFavorite) "В любимых" else "Нравится",
                    active = isFavorite,
                    onClick = onToggleFavorite,
                )
                ActionIcon(R.drawable.ic_lyrics, "Текст", active = false, onClick = onOpenLyrics)
                ActionIcon(R.drawable.ic_queue_music, "Очередь", active = false, onClick = onOpenQueue)
                ActionIcon(R.drawable.ic_playlist_add, "Плейлист", active = false, onClick = onAddToPlaylist)
                ActionIcon(R.drawable.ic_people, roomCode ?: "Вместе", active = roomCode != null, onClick = onOpenTogether)
            }

            Spacer(Modifier.height(12.dp))
            when {
                error != null -> Column(Modifier.fillMaxWidth()) {
                    Text(error, color = scheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onRetry) { Text("Повторить") }
                        OutlinedButton(onClick = onNext) { Text("Следующий") }
                    }
                }
                loading -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("  Загружаем трек…", style = MaterialTheme.typography.bodyMedium)
                }
            }

            // Живая волна в такт музыке (цвета — от обложки).
            // Нажали на волну — выбрать её вид.
            if (waveStyle != null) {
                AudioWave(
                    source = LocalNowPlaying.current.levels,
                    playing = isPlaying && !loading,
                    style = waveStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Выбрать вид волны", onClick = onWaveClick)
                        .padding(vertical = 4.dp),
                )
            }

            val duration = track.durationMs
            if (duration != null && duration > 0) {
                WavySeekBar(
                    fraction = stats.positionMs.toFloat() / duration,
                    playing = isPlaying,
                    color = scheme.primary,
                    onSeek = { onSeekTo((it * duration).toLong()) },
                    onDragFraction = { dragFraction = it },
                )
                val shownPos = dragFraction?.let { (it * duration).toLong() } ?: stats.positionMs
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(shownPos), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    if (qualityLabel != null) {
                        Surface(shape = RoundedCornerShape(6.dp), color = scheme.surfaceContainerHigh) {
                            Text(qualityLabel, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Text(formatTime(duration), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Как у стримингов: перемешать · назад · играть · вперёд · повтор.
                if (extras != null) {
                    ToggleIcon(R.drawable.ic_shuffle, "Перемешать", active = extras.shuffle, onClick = onShuffle)
                }
                ControlButton(R.drawable.ic_skip_previous, "Назад", canControl, onClick = onPrevious)
                PlayButton(isPlaying, enabled = canControl, onClick = onTogglePlay)
                ControlButton(R.drawable.ic_skip_next, "Следующий трек", canControl, onClick = onNext)
                if (extras != null) {
                    ToggleIcon(
                        if (extras.repeat == RepeatMode.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                        when (extras.repeat) {
                            RepeatMode.OFF -> "Повтор выключен"
                            RepeatMode.ALL -> "Повтор списка"
                            RepeatMode.ONE -> "Повтор песни"
                        },
                        active = extras.repeat != RepeatMode.OFF,
                        onClick = onRepeat,
                    )
                }
            }
            if (!canControl) {
                Text("Плеером управляет только хост", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            // «Далее» — нажмите, чтобы открыть всю очередь.
            Surface(onClick = onOpenQueue, color = scheme.surfaceContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_queue_music), contentDescription = null, tint = scheme.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Далее", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        Text(nextUp?.title ?: "Очередь пуста", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("Очередь", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                }
            }
            if (showDebug) {
                Text(
                    "расхождение ${stats.driftMs ?: "—"} мс · скорость ${"%.3f".format(stats.speed)} · перемоток ${stats.seeks}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** «Таблетка» действия под названием трека. */
/** Кнопка-кружок с подписью под ним (для ряда действий в плеере). Включённая — залита цветом. */
@Composable
private fun ActionIcon(icon: Int, label: String, active: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = label) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 4.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = if (active) scheme.primary else scheme.surfaceContainerHigh,
            contentColor = if (active) scheme.onPrimary else scheme.onSurface,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp)) }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) scheme.primary else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Переключатель (перемешать / повтор): включённый подсвечен цветом и точкой снизу. */
@Composable
private fun ToggleIcon(icon: Int, description: String, active: Boolean, onClick: () -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(painterResource(icon), contentDescription = description, tint = color) }
        Box(Modifier.size(4.dp).background(if (active) color else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(2.dp)))
    }
}

/** Кнопка управления — скруглённый квадрат. */
@Composable
private fun ControlButton(icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.size(width = 60.dp, height = 56.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(28.dp))
        }
    }
}

/** Большая кнопка «играть/пауза»: на паузе круглая, во время игры — скруглённый квадрат. */
@Composable
private fun PlayButton(isPlaying: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val cornerAnim by animateDpAsState(if (isPlaying) 24.dp else 40.dp, spring(dampingRatio = 0.5f), label = "corner")
    val corner = cornerAnim.coerceAtLeast(0.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.size(width = 88.dp, height = 68.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (isPlaying) "Пауза" else "Играть",
                modifier = Modifier.size(40.dp),
            )
        }
    }
}

/** Значок устройства вывода звука. */
fun outputIcon(kind: io.github.glugchik.listentogether.player.OutputKind): Int = when (kind) {
    io.github.glugchik.listentogether.player.OutputKind.PHONE -> R.drawable.ic_phone_android
    io.github.glugchik.listentogether.player.OutputKind.BLUETOOTH -> R.drawable.ic_bluetooth
    io.github.glugchik.listentogether.player.OutputKind.WIRED -> R.drawable.ic_headphones
    io.github.glugchik.listentogether.player.OutputKind.USB -> R.drawable.ic_usb
}
