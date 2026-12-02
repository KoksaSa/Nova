package ai.nova.core.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/** Готовая картинка QR: [size]×[size] модулей, true — тёмный. Рисуется и на Android, и в Compose Desktop. */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    fun isDark(x: Int, y: Int): Boolean = x in 0 until size && y in 0 until size && modules[y * size + x]
}

/**
 * QR-коды без сервисов Google: одна и та же библиотека кодирует связку на компьютере
 * и разбирает кадр камеры на телефоне.
 */
object QrCodes {

    /** Матрица QR для [text]; [size] — желаемая сторона в модулях (0 — минимально возможная). */
    fun encode(text: String, size: Int = 0): QrMatrix {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 2)
        val matrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val side = matrix.width
        val modules = BooleanArray(side * side)
        for (y in 0 until side) for (x in 0 until side) modules[y * side + x] = matrix.get(x, y)
        return QrMatrix(side, modules)
    }

    /** Текст из кадра камеры (ARGB-пиксели), иначе null. */
    fun decode(pixels: IntArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val source = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
        val reader = MultiFormatReader().apply { setHints(hints) }
        // Сначала обычная бинаризация, затем гистограммная: на бликующем экране помогает вторая.
        for (binarizer in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            val result = runCatching { reader.decodeWithState(BinaryBitmap(binarizer)) }.getOrNull()
            reader.reset()
            if (result != null) return result.text
        }
        return null
    }
}
