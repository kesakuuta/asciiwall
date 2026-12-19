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

    /** Видео -> последовательность ASCII-кадров (яркость + RGB на ячейку). */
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

            val reqW: Int
            val reqH: Int
            if (srcAspect > target) {
                reqH = (cols / target).roundToInt()
                reqW = (reqH * srcAspect).roundToInt()
            } else {
                reqW = cols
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

                    // The pixel loop is native Rust when the JNI library is present.
                    // A bit-identical Kotlin fallback keeps the app functional without NDK.
                    val frame = RustCore.convertArgbToFrame(px, cols, rows)
                    frames.add(frame)
                    prev = frame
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
