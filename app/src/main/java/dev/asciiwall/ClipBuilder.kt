package dev.asciiwall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Потолок памяти под кадры клипа. */
private const val MAX_CLIP_BYTES = 72L * 1024 * 1024

object ClipBuilder {

    class Result(val clip: AsciiClip, val note: String?)

    /**
     * Видео -> последовательность ASCII-кадров (яркость + цвет на ячейку).
     * Быстрый путь: последовательное декодирование MediaCodec и выборка нескольких пикселей на ячейку
     * прямо из YUV-плоскостей. Если декодер устройства не отдаёт нормальный YUV_420_888,
     * падаем на медленный, но универсальный MediaMetadataRetriever.
     */
    suspend fun build(
        ctx: Context,
        uri: Uri,
        p: BuildParams,
        onProgress: (Float) -> Unit,
    ): Result = withContext(Dispatchers.Default) {
        try {
            buildFast(ctx, uri, p, onProgress) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onProgress(0f)
            buildSlow(ctx, uri, p, onProgress) { ensureActive() }
        }
    }

    private class Layout(val cols: Int, val rows: Int, val total: Int, val target: Float, val note: String?)

    private fun layout(ctx: Context, p: BuildParams, srcAspect: Float, durationUs: Long): Layout {
        val dm = ctx.resources.displayMetrics
        val target = when (p.aspect) {
            AspectMode.SOURCE -> srcAspect
            AspectMode.PHONE ->
                min(dm.widthPixels, dm.heightPixels).toFloat() / max(dm.widthPixels, dm.heightPixels)
            AspectMode.WIDE -> 16f / 9f
        }
        val cols = p.cols
        val rows = (cols / target * p.cellAspect).roundToInt().coerceAtLeast(8)
        val wanted = p.fps * p.seconds
        val byDuration = if (durationUs > 0) (durationUs / 1_000_000.0 * p.fps).toInt() else wanted
        var total = min(wanted, byDuration).coerceAtLeast(1)
        var note: String? = null
        val cap = (MAX_CLIP_BYTES / (cols.toLong() * rows * 4)).toInt().coerceAtLeast(1)
        if (total > cap) {
            total = cap
            note = "Клип ограничен до $cap кадров (память). Уменьшите детализацию, чтобы влезло больше."
        }
        return Layout(cols, rows, total, target, note)
    }

    // ------------------------------------------------------------------ быстрый путь

    private fun buildFast(
        ctx: Context, uri: Uri, p: BuildParams,
        onProgress: (Float) -> Unit, check: () -> Unit,
    ): Result {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            var track = -1
            for (i in 0 until extractor.trackCount) {
                val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("video/")) { track = i; break }
            }
            if (track < 0) error("в файле нет видеодорожки")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val rotation = if (inFormat.containsKey(MediaFormat.KEY_ROTATION))
                inFormat.getInteger(MediaFormat.KEY_ROTATION) else 0
            val srcW = inFormat.getInteger(MediaFormat.KEY_WIDTH)
            val srcH = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val swap = rotation == 90 || rotation == 270
            val srcAspect = if (swap) srcH.toFloat() / srcW else srcW.toFloat() / srcH
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION))
                inFormat.getLong(MediaFormat.KEY_DURATION) else 0L

            val lay = layout(ctx, p, srcAspect, durationUs)
            val cols = lay.cols
            val rows = lay.rows
            val n = cols * rows
            val total = lay.total
            val frameUs = 1_000_000.0 / p.fps

            inFormat.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(inFormat, null, null, 0)
            dec.start()

            val frames = ArrayList<ByteArray>(total)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var basePts = Long.MIN_VALUE
            var k = 0

            while (!outputDone && k < total) {
                check()
                // Кормим декодер, пока есть свободные входные буферы.
                while (!inputDone) {
                    val ii = dec.dequeueInputBuffer(0)
                    if (ii < 0) break
                    val buf = dec.getInputBuffer(ii)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        dec.queueInputBuffer(ii, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }

                val oi = dec.dequeueOutputBuffer(info, 5_000)
                if (oi < 0) continue
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                if (info.size > 0) {
                    if (basePts == Long.MIN_VALUE) basePts = info.presentationTimeUs
                    val rel = info.presentationTimeUs - basePts
                    // Нужен ли этот кадр какому-то из целевых моментов?
                    if (k < total && rel >= k * frameUs - 1000) {
                        val img = dec.getOutputImage(oi) ?: error("декодер не отдаёт Image")
                        val sampled = try {
                            if (img.format != ImageFormat.YUV_420_888) error("формат ${img.format}")
                            sampleImage(img, rotation, lay.target, cols, rows)
                        } finally {
                            img.close()
                        }
                        // Если исходник реже целевого fps, один кадр закрывает несколько слотов.
                        while (k < total && rel >= k * frameUs - 1000) {
                            frames.add(sampled)
                            k++
                        }
                        onProgress(k.toFloat() / total)
                    }
                }
                dec.releaseOutputBuffer(oi, false)
                if (eos) outputDone = true
            }
            if (frames.isEmpty()) error("не удалось декодировать ни одного кадра")
            return Result(AsciiClip(cols, rows, p.fps.toFloat(), lay.target, frames), lay.note)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    /**
     * Берёт из YUV-кадра по S×S отсчётов на каждую ячейку сетки, усредняет, переводит в RGB.
     * Читаются только нужные пиксели (десятки тысяч), а не весь кадр.
     */
    private fun sampleImage(img: Image, rotation: Int, target: Float, cols: Int, rows: Int): ByteArray {
        val crop = img.cropRect
        val cw = crop.width()
        val ch = crop.height()
        val rot = ((rotation % 360) + 360) % 360
        val dw = if (rot == 90 || rot == 270) ch else cw
        val dh = if (rot == 90 || rot == 270) cw else ch

        // Область кадра (в «экранных» координатах), которая попадёт в сетку: cover-обрезка.
        val x0: Float
        val y0: Float
        val rw: Float
        val rh: Float
        if (dw.toFloat() / dh > target) {
            rh = dh.toFloat(); rw = dh * target
            x0 = (dw - rw) / 2f; y0 = 0f
        } else {
            rw = dw.toFloat(); rh = dw / target
            x0 = 0f; y0 = (dh - rh) / 2f
        }

        val py = img.planes[0]
        val pu = img.planes[1]
        val pv = img.planes[2]
        val yb = py.buffer
        val ub = pu.buffer
        val vb = pv.buffer
        val yRow = py.rowStride
        val yPix = py.pixelStride
        val uRow = pu.rowStride
        val uPix = pu.pixelStride
        val vRow = pv.rowStride
        val vPix = pv.pixelStride

        val cellPx = rw / cols
        val s = (cellPx / 3f).roundToInt().coerceIn(1, 4)
        val hd = dh >= 720
        val n = cols * rows
        val out = ByteArray(n * 4)

        for (cy in 0 until rows) {
            for (cx in 0 until cols) {
                var sy = 0
                var su = 0
                var sv = 0
                for (j in 0 until s) {
                    val dy = y0 + (cy + (j + 0.5f) / s) * (rh / rows)
                    for (i in 0 until s) {
                        val dx = x0 + (cx + (i + 0.5f) / s) * (rw / cols)
                        val ix = dx.toInt().coerceIn(0, dw - 1)
                        val iy = dy.toInt().coerceIn(0, dh - 1)
                        val px: Int
                        val pyy: Int
                        when (rot) {
                            90 -> { px = iy; pyy = ch - 1 - ix }
                            180 -> { px = cw - 1 - ix; pyy = ch - 1 - iy }
                            270 -> { px = cw - 1 - iy; pyy = ix }
                            else -> { px = ix; pyy = iy }
                        }
                        val sx = px.coerceIn(0, cw - 1)
                        val sy2 = pyy.coerceIn(0, ch - 1)
                        sy += yb.get((crop.top + sy2) * yRow + (crop.left + sx) * yPix).toInt() and 255
                        su += ub.get(((crop.top + sy2) / 2) * uRow + ((crop.left + sx) / 2) * uPix).toInt() and 255
                        sv += vb.get(((crop.top + sy2) / 2) * vRow + ((crop.left + sx) / 2) * vPix).toInt() and 255
                    }
                }
                val cnt = s * s
                val yy = sy.toFloat() / cnt - 16f
                val uu = su.toFloat() / cnt - 128f
                val vv = sv.toFloat() / cnt - 128f
                val yl = 1.164f * yy
                val r: Float
                val g: Float
                val b: Float
                if (hd) {
                    r = yl + 1.793f * vv
                    g = yl - 0.213f * uu - 0.533f * vv
                    b = yl + 2.112f * uu
                } else {
                    r = yl + 1.596f * vv
                    g = yl - 0.392f * uu - 0.813f * vv
                    b = yl + 2.017f * uu
                }
                val i = cy * cols + cx
                out[i] = (yy * 255f / 219f).coerceIn(0f, 255f).toInt().toByte()
                out[n + 3 * i] = r.coerceIn(0f, 255f).toInt().toByte()
                out[n + 3 * i + 1] = g.coerceIn(0f, 255f).toInt().toByte()
                out[n + 3 * i + 2] = b.coerceIn(0f, 255f).toInt().toByte()
            }
        }
        return out
    }

    // ------------------------------------------------------------------ запасной путь

    private fun buildSlow(
        ctx: Context, uri: Uri, p: BuildParams,
        onProgress: (Float) -> Unit, check: () -> Unit,
    ): Result {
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

            val lay = layout(ctx, p, srcAspect, durMs * 1000)
            val cols = lay.cols
            val rows = lay.rows
            val target = lay.target
            val total = lay.total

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
                check()
                val tUs = i * 1_000_000L / p.fps
                val bmp = retriever.getScaledFrameAtTime(
                    tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, reqW, reqH,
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
            return Result(AsciiClip(cols, rows, p.fps.toFloat(), target, frames), lay.note)
        } finally {
            retriever.release()
        }
    }
}
