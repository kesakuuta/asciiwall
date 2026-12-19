package dev.asciiwall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ClipBuilder {
    private const val MAX_CLIP_MEMORY_BYTES = 64L * 1024L * 1024L

    /** Видео -> последовательность ASCII-кадров (яркость + цвет на ячейку). */
    suspend fun build(
        ctx: Context,
        uri: Uri,
        p: BuildParams,
        onProgress: (Float) -> Unit,
    ): AsciiClip = withContext(Dispatchers.Default) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(ctx, uri)
            val durMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L

            val first = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("в файле нет видеокадров")
            val srcAspect = first.width.toFloat() / first.height
            first.recycle()

            val dm = ctx.resources.displayMetrics
            val target = when (p.aspect) {
                AspectMode.SOURCE -> srcAspect
                AspectMode.PHONE ->
                    min(dm.widthPixels, dm.heightPixels).toFloat() / max(dm.widthPixels, dm.heightPixels)
                AspectMode.WIDE -> 16f / 9f
            }

            val cols = p.cols
            val rows = (cols / target * CELL_ASPECT).roundToInt().coerceAtLeast(8)
            val total = min((durMs / 1000f * p.fps).toInt(), p.fps * p.seconds).coerceAtLeast(1)
            val bytesPerFrame = cols.toLong() * rows * 4L
            val estimatedBytes = bytesPerFrame * total
            require(estimatedBytes <= MAX_CLIP_MEMORY_BYTES) {
                "слишком большой клип для памяти. уменьши длительность или детализацию"
            }

            // Запрашиваем кадр с запасом (2x к сетке), чтобы потом усреднить.
            val reqW: Int
            val reqH: Int
            if (srcAspect > target) {
                reqH = (cols * 2 / target).roundToInt()
                reqW = (reqH * srcAspect).roundToInt()
            } else {
                reqW = cols * 2
                reqH = (reqW / srcAspect).roundToInt()
            }

            val small = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
            val sc = Canvas(small)
            val filter = Paint(Paint.FILTER_BITMAP_FLAG)
            val px = IntArray(cols * rows)
            val n = cols * rows
            val frames = ArrayList<ByteArray>(total)
            var prev: ByteArray? = null

            for (i in 0 until total) {
                ensureActive()
                val tUs = i * 1_000_000L / p.fps
                val bmp = retriever.getScaledFrameAtTime(
                    tUs, MediaMetadataRetriever.OPTION_CLOSEST, reqW, reqH,
                )
                if (bmp == null) {
                    frames.add(prev ?: ByteArray(n * 4))
                } else {
                    val bw = bmp.width
                    val bh = bmp.height
                    val src = if (bw.toFloat() / bh > target) {
                        val cw = (bh * target).roundToInt().coerceAtMost(bw)
                        val x0 = (bw - cw) / 2
                        Rect(x0, 0, x0 + cw, bh)
                    } else {
                        val ch = (bw / target).roundToInt().coerceAtMost(bh)
                        val y0 = (bh - ch) / 2
                        Rect(0, y0, bw, y0 + ch)
                    }
                    sc.drawColor(Color.BLACK)
                    sc.drawBitmap(bmp, src, Rect(0, 0, cols, rows), filter)
                    bmp.recycle()
                    small.getPixels(px, 0, cols, 0, 0, cols, rows)

                    val f = ByteArray(n * 4)
                    for (k in 0 until n) {
                        val c = px[k]
                        val r = (c shr 16) and 255
                        val g = (c shr 8) and 255
                        val b = c and 255
                        f[k] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
                        f[n + 3 * k] = r.toByte()
                        f[n + 3 * k + 1] = g.toByte()
                        f[n + 3 * k + 2] = b.toByte()
                    }
                    frames.add(f)
                    prev = f
                }
                onProgress((i + 1f) / total)
            }
            small.recycle()
            AsciiClip(cols, rows, p.fps.toFloat(), target, frames)
        } finally {
            retriever.release()
        }
    }
}
