package io.github.glugchik.listentogether.poster

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import androidx.palette.graphics.Palette

/** Вид постера. */
enum class PosterStyle(val title: String) { DARK("Тёмный"), COLOR("Цвет"), LIGHT("Светлый") }

/** Размер: для сторис (9:16) или квадрат для ленты. */
enum class PosterFormat(val title: String, val width: Int, val height: Int) {
    STORY("Сторис", 1080, 1920), SQUARE("Квадрат", 1080, 1080)
}

/**
 * Рисует постер «строчки из песни»: обложка, выбранные строки, название и исполнитель.
 * Всё рисуется на телефоне, ничего никуда не отправляется. Текст — только как обычный текст.
 */
object PosterRenderer {
    const val MAX_LINES = 6
    private const val MAX_LINE_CHARS = 160

    fun render(
        art: Bitmap?,
        title: String,
        artist: String?,
        lines: List<String>,
        style: PosterStyle,
        format: PosterFormat,
    ): Bitmap {
        val w = format.width
        val h = format.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val colors = colorsFor(art, style)

        // Фон
        when (style) {
            PosterStyle.DARK -> {
                c.drawColor(Color.BLACK)
                if (art != null) {
                    // «Размытие» без лишних библиотек: уменьшаем обложку до крошечной и растягиваем обратно.
                    val tiny = art.scale(16, 16)
                    val blurred = tiny.scale(w, h)
                    c.drawBitmap(blurred, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                    c.drawColor(Color.argb(150, 0, 0, 0))
                }
            }
            else -> {
                val p = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors.bgTop, colors.bgBottom, Shader.TileMode.CLAMP) }
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            }
        }

        val pad = w * 0.09f
        val contentW = (w - pad * 2).toInt()
        val story = format == PosterFormat.STORY

        // Обложка
        val artSize = if (story) w * 0.64f else w * 0.32f
        val artTop = if (story) h * 0.09f else pad
        val artRect = RectF(pad, artTop, pad + artSize, artTop + artSize)
        drawArtwork(c, art, artRect, colors)

        // Название и исполнитель
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.text; textSize = if (story) 78f else 60f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.subtext; textSize = if (story) 56f else 44f }
        val metaLeft: Float
        val metaTop: Float
        val metaWidth: Int
        if (story) {
            metaLeft = pad; metaTop = artRect.bottom + 56f; metaWidth = contentW
        } else {
            metaLeft = artRect.right + 36f; metaTop = artRect.top + 10f; metaWidth = (w - pad - metaLeft).toInt()
        }
        val titleLayout = layout(title.take(200), titlePaint, metaWidth, maxLines = 2)
        c.save(); c.translate(metaLeft, metaTop); titleLayout.draw(c); c.restore()
        var y = metaTop + titleLayout.height + 8f
        if (!artist.isNullOrBlank()) {
            val artistLayout = layout(artist.take(100), artistPaint, metaWidth, maxLines = 1)
            c.save(); c.translate(metaLeft, y); artistLayout.draw(c); c.restore()
            y += artistLayout.height
        }

        // Строки песни: крупно, слева; подбираем размер, чтобы всё влезло
        val textTop = if (story) y + 70f else maxOf(artRect.bottom, y) + 60f
        val footer = 120f
        val available = h - textTop - footer - pad * 0.5f
        val clean = lines.map { it.trim().take(MAX_LINE_CHARS) }.filter { it.isNotEmpty() }.take(MAX_LINES)
        val text = clean.joinToString("\n")
        val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.text; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        var size = if (story) 108f else 84f
        var body: StaticLayout
        while (true) {
            linePaint.textSize = size
            body = layout(text, linePaint, contentW, maxLines = 40, spacing = 1.12f)
            if (body.height <= available || size <= 36f) break
            size -= 4f
        }
        // Полоска-акцент слева от строк
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.accent }
        val bodyTop = textTop + if (story) ((available - body.height) / 2.5f).coerceAtLeast(0f) else 0f
        c.drawRoundRect(RectF(pad - 40f, bodyTop + 10f, pad - 26f, bodyTop + body.height - 8f), 6f, 6f, bar)
        c.save(); c.translate(pad, bodyTop); body.draw(c); c.restore()

        // Подпись внизу: логотип «два круга» и Unison
        val markY = h - pad * 0.5f - 40f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeWidth = 6f; color = colors.subtext }
        c.drawCircle(pad + 24f, markY, 24f, ring)
        c.drawCircle(pad + 52f, markY, 24f, ring)
        val brand = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.subtext; textSize = 44f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        c.drawText("Unison", pad + 100f, markY + 15f, brand)
        return out
    }

    private fun drawArtwork(c: Canvas, art: Bitmap?, r: RectF, colors: Colors) {
        val radius = r.width() * 0.08f
        if (art == null) {
            c.drawRoundRect(r, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.accent })
            return
        }
        val side = minOf(art.width, art.height)
        val square = Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side)
        val scaled = square.scale(r.width().toInt().coerceAtLeast(1), r.height().toInt().coerceAtLeast(1))
        val shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setTranslate(r.left, r.top) })
        }
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
        c.drawRoundRect(RectF(r.left, r.top + 14f, r.right, r.bottom + 14f), radius, radius, shadow)
        c.drawRoundRect(r, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
    }

    private fun layout(text: String, paint: TextPaint, width: Int, maxLines: Int, spacing: Float = 1f): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, spacing)
            .setMaxLines(maxLines)
            .setEllipsize(android.text.TextUtils.TruncateAt.END)
            .build()

    private data class Colors(val bgTop: Int, val bgBottom: Int, val text: Int, val subtext: Int, val accent: Int)

    private fun colorsFor(art: Bitmap?, style: PosterStyle): Colors {
        val palette = art?.let { Palette.from(it).generate() }
        val vibrant = palette?.vibrantSwatch?.rgb ?: palette?.dominantSwatch?.rgb ?: Color.rgb(90, 90, 110)
        val muted = palette?.darkMutedSwatch?.rgb ?: palette?.darkVibrantSwatch?.rgb ?: Color.rgb(30, 30, 36)
        return when (style) {
            PosterStyle.DARK -> Colors(Color.BLACK, Color.BLACK, Color.WHITE, Color.argb(190, 255, 255, 255), lighten(vibrant, 0.25f))
            PosterStyle.COLOR -> Colors(
                ColorUtils.blendARGB(vibrant, Color.BLACK, 0.15f), ColorUtils.blendARGB(muted, Color.BLACK, 0.35f),
                Color.WHITE, Color.argb(200, 255, 255, 255), Color.WHITE,
            )
            PosterStyle.LIGHT -> Colors(
                ColorUtils.blendARGB(vibrant, Color.WHITE, 0.88f), ColorUtils.blendARGB(vibrant, Color.WHITE, 0.72f),
                Color.rgb(20, 20, 24), Color.argb(170, 20, 20, 24), ColorUtils.blendARGB(vibrant, Color.BLACK, 0.2f),
            )
        }
    }

    private fun lighten(color: Int, amount: Float) = ColorUtils.blendARGB(color, Color.WHITE, amount)
}
