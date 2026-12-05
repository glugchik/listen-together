package io.github.glugchik.listentogether.ui.components

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.glugchik.listentogether.room.InviteLinks
import org.junit.Assert.assertEquals
import org.junit.Test

class QrMatrixTest {
    @Test
    fun `QR со ссылкой-приглашением читается обратно`() {
        val link = InviteLinks.linkFor("V2Z382")
        val cells = QrMatrix.encode(link)
        // рисуем в картинку (по 4 пикселя на клетку + белая рамка) и читаем тем же ZXing
        val scale = 4
        val quiet = 4
        val n = (cells.size + quiet * 2) * scale
        val pixels = IntArray(n * n) { 0xFFFFFF }
        for (y in cells.indices) for (x in cells[y].indices) if (cells[y][x]) {
            for (dy in 0 until scale) for (dx in 0 until scale) pixels[((y + quiet) * scale + dy) * n + (x + quiet) * scale + dx] = 0
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n, n, pixels)))
        assertEquals(link, QRCodeReader().decode(bitmap).text)
    }
}
