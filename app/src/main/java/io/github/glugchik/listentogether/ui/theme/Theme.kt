package io.github.glugchik.listentogether.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette

/**
 * Цвета, вытащенные из обложки: акцент (кнопки, ползунок) и основа (фон).
 */
data class ArtworkColors(val accent: Color, val base: Color)

/** Анализ картинки: самый «яркий» цвет — акцент, самый частый — основа фона. */
fun Palette.toArtworkColors(): ArtworkColors? {
    val accent = (vibrantSwatch ?: lightVibrantSwatch ?: dominantSwatch)?.rgb ?: return null
    val base = (darkMutedSwatch ?: dominantSwatch ?: mutedSwatch)?.rgb ?: accent
    return ArtworkColors(Color(accent), Color(base))
}

private fun mix(a: Color, b: Color, amountOfB: Float): Color = b.copy(alpha = amountOfB).compositeOver(a)

/** Осветляем акцент, пока он не станет хорошо заметен на тёмном фоне. */
private fun brighten(c: Color): Color {
    var x = c
    var i = 0
    while (x.luminance() < 0.35f && i < 10) {
        x = mix(x, Color.White, 0.18f)
        i++
    }
    return x
}

/** Тёмная схема цветов на основе обложки. */
fun schemeFromArtwork(colors: ArtworkColors): ColorScheme {
    val primary = brighten(colors.accent)
    val onPrimary = if (primary.luminance() > 0.45f) Color(0xFF111111) else Color.White
    val background = mix(colors.base, Color.Black, 0.82f)
    return darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = mix(colors.accent, Color.Black, 0.55f),
        onPrimaryContainer = Color.White,
        secondary = primary,
        onSecondary = onPrimary,
        secondaryContainer = mix(colors.accent, Color.Black, 0.65f),
        onSecondaryContainer = Color.White,
        tertiary = primary,
        background = background,
        onBackground = Color(0xFFF2F2F2),
        surface = background,
        onSurface = Color(0xFFF2F2F2),
        surfaceVariant = mix(colors.base, Color.Black, 0.62f),
        onSurfaceVariant = Color(0xFFCFCFCF),
        surfaceContainerLowest = mix(colors.base, Color.Black, 0.88f),
        surfaceContainerLow = mix(colors.base, Color.Black, 0.78f),
        surfaceContainer = mix(colors.base, Color.Black, 0.72f),
        surfaceContainerHigh = mix(colors.base, Color.Black, 0.66f),
        surfaceContainerHighest = mix(colors.base, Color.Black, 0.6f),
        outline = Color(0xFF8A8A8A),
        outlineVariant = Color(0xFF444444),
    )
}

/** Схема, когда обложки нет: системные цвета Material You (Android 12+) или стандартные тёмные. */
private fun defaultScheme(context: Context): ColorScheme =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(context) else darkColorScheme()

/**
 * Тема приложения. Цвета плавно перетекают при смене трека.
 */
@Composable
fun ListenTogetherTheme(artwork: ArtworkColors?, content: @Composable () -> Unit) {
    val target = artwork?.let(::schemeFromArtwork) ?: defaultScheme(LocalContext.current)
    MaterialTheme(colorScheme = animateScheme(target), content = content)
}

@Composable
private fun animate(c: Color): Color {
    val v by animateColorAsState(c, tween(700), label = "color")
    return v
}

@Composable
private fun animateScheme(s: ColorScheme): ColorScheme = s.copy(
    primary = animate(s.primary),
    onPrimary = animate(s.onPrimary),
    primaryContainer = animate(s.primaryContainer),
    secondary = animate(s.secondary),
    secondaryContainer = animate(s.secondaryContainer),
    background = animate(s.background),
    surface = animate(s.surface),
    surfaceVariant = animate(s.surfaceVariant),
    surfaceContainerLow = animate(s.surfaceContainerLow),
    surfaceContainer = animate(s.surfaceContainer),
    surfaceContainerHigh = animate(s.surfaceContainerHigh),
    surfaceContainerHighest = animate(s.surfaceContainerHighest),
)
