package io.github.glugchik.listentogether.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.glugchik.listentogether.room.Reactions
import io.github.glugchik.listentogether.room.ServerMessage
import kotlinx.coroutines.flow.SharedFlow
import kotlin.random.Random

/** Ряд кнопок-реакций (в комнате, в плеере). */
@Composable
fun ReactionBar(onReact: (String) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Reactions.all.forEach { (key, emoji) ->
            Surface(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onReact(key) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 22.sp) }
            }
        }
    }
}

private class Floating(val id: Long, val emoji: String, val nick: String?, val xFraction: Float, val drift: Float)

/**
 * Летящие реакции поверх всего экрана: эмодзи поднимается снизу справа, слегка покачиваясь, и тает.
 * Ник — только как обычный текст.
 */
@Composable
fun ReactionOverlay(reactions: SharedFlow<ServerMessage.Reaction>, nickOf: (String) -> String?) {
    val items = remember { mutableStateListOf<Floating>() }
    val currentNickOf by rememberUpdatedState(nickOf)
    LaunchedEffect(reactions) {
        var counter = 0L
        reactions.collect { r ->
            val emoji = Reactions.emoji(r.emoji) ?: return@collect
            if (items.size >= MAX_ON_SCREEN) items.removeAt(0)
            items += Floating(counter++, emoji, currentNickOf(r.memberId), Random.nextFloat(), Random.nextFloat() * 2f - 1f)
        }
    }
    Box(Modifier.fillMaxSize()) {
        items.toList().forEach { f ->
            key(f.id) { FloatingReaction(f) { items.remove(f) } }
        }
    }
}

@Composable
private fun FloatingReaction(f: Floating, onDone: () -> Unit) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(f.id) {
        t.animateTo(1f, tween(FLIGHT_MS, easing = LinearEasing))
        onDone()
    }
    val p = t.value
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(end = (16 + f.xFraction * 90).dp, bottom = 150.dp)
                .offset(
                    x = (kotlin.math.sin(p * 6f) * 14f * f.drift).dp,
                    y = (-p * 380f).dp,
                )
                .graphicsLayer {
                    val pop = if (p < 0.12f) p / 0.12f else 1f
                    scaleX = 0.6f + 0.4f * pop
                    scaleY = 0.6f + 0.4f * pop
                    alpha = if (p > 0.65f) ((1f - p) / 0.35f).coerceIn(0f, 1f) else 1f
                },
        ) {
            Text(f.emoji, fontSize = 38.sp)
            if (f.nick != null) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.75f)) {
                    Text(
                        f.nick,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

private const val FLIGHT_MS = 2600
private const val MAX_ON_SCREEN = 14
