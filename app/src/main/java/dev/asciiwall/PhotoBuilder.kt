package dev.asciiwall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Однократное преобразование фотографии в один ASCII-кадр. */
object PhotoBuilder {
    suspend fun build(
        ctx: Context,
        uri: Uri,
        p: BuildParams,
        onProgress: (Float) -> Unit,
    ): AsciiClip = withContext(Dispatchers.Default) {
        val source = ImageDecoder.createSource(ctx.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val maxSide = 4096
            val scale = min(1f, maxSide.toFloat() / max(info.size.width, info.size.height))
            if (scale < 1f) {
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.isMutableRequired = false
        }.copy(Bitmap.Config.ARGB_8888, false)

        try {
            coroutineContext.ensureActive()
            val srcAspect = decoded.width.toFloat() / decoded.height
            val dm = ctx.resources.displayMetrics
            val target = when (p.aspect) {
                AspectMode.SOURCE -> srcAspect
                AspectMode.PHONE -> min(dm.widthPixels, dm.heightPixels).toFloat() /
                    max(dm.widthPixels, dm.heightPixels)
                AspectMode.WIDE -> 16f / 9f
            }
            val cols = p.cols.coerceIn(40, 140)
            val rows = (cols / target * CELL_ASPECT).roundToInt().coerceAtLeast(8)
            val small = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(small)
            canvas.drawColor(Color.BLACK)
            val src: Rect = if (srcAspect > target) {
                val width = (decoded.height * target).roundToInt().coerceAtMost(decoded.width)
                val left = (decoded.width - width) / 2
                Rect(left, 0, left + width, decoded.height)
            } else {
                val height = (decoded.width / target).roundToInt().coerceAtMost(decoded.height)
                val top = (decoded.height - height) / 2
                Rect(0, top, decoded.width, top + height)
            }
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(decoded, src, Rect(0, 0, cols, rows), paint)
            val pixels = IntArray(cols * rows)
            small.getPixels(pixels, 0, cols, 0, 0, cols, rows)
            val cells = cols * rows
            val frame = ByteArray(cells * 4)
            for (i in 0 until cells) {
                if (i % cols == 0) coroutineContext.ensureActive()
                val color = pixels[i]
                val red = Color.red(color)
                val green = Color.green(color)
                val blue = Color.blue(color)
                frame[i] = ((red * 299 + green * 587 + blue * 114) / 1000).toByte()
                frame[cells + i * 3] = red.toByte()
                frame[cells + i * 3 + 1] = green.toByte()
                frame[cells + i * 3 + 2] = blue.toByte()
            }
            small.recycle()
            onProgress(1f)
            AsciiClip(cols, rows, 1f, target, listOf(frame))
        } finally {
            decoded.recycle()
        }
    }
}
