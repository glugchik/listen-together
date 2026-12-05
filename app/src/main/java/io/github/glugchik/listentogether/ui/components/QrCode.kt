package io.github.glugchik.listentogether.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR-код как сетка «чёрная клетка / белая клетка». Отдельно от рисования — чтобы проверять тестами. */
object QrMatrix {
    fun encode(text: String): Array<BooleanArray> {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        return Array(m.height) { y -> BooleanArray(m.width) { x -> m[x, y] } }
    }
}

/**
 * QR-код: всегда чёрный на белом с белой рамкой — так его уверенно читает любая камера,
 * даже если вокруг тёмная тема.
 */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val cells = remember(text) { QrMatrix.encode(text) }
    Canvas(modifier) {
        val quiet = 2 // белая рамка в клетках (нужна сканерам)
        val n = cells.size + quiet * 2
        val cell = size.minDimension / n
        drawRect(Color.White, size = Size(cell * n, cell * n))
        for (y in cells.indices) for (x in cells[y].indices) {
            if (cells[y][x]) {
                // +0.5 пикселя, чтобы между клетками не было тонких белых щелей
                drawRect(Color.Black, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}
