package dev.asciiwall

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min

/**
 * Renders an ASCII clip. Fixed-colour palettes are drawn one text run per row
 * instead of one Canvas.drawText call per cell. This cuts thousands of JNI /
 * Canvas calls per frame while preserving the glyph-based luminance detail.
 */
class AsciiRenderer(
    private val clip: AsciiClip,
    settings: RenderSettings,
    private val outW: Int,
    private val outH: Int,
) {
    private val bg = 0xFF050706.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }

    private val cellH: Float
    private val cellW: Float
    private val offX: Float
    private val offY: Float
    private val baseline: Float

    private var ramp: CharArray = charArrayOf(' ')
    private val rowChars = CharArray(clip.cols)
    private var paletteColor = 0xFFE8EAE6.toInt()

    var settings: RenderSettings = settings
        set(value) {
            if (field == value) return
            field = value
            applySettings()
        }

    private var layer: Bitmap? = null
    private var layerCanvas: Canvas? = null
    private val levels = ArrayList<Pair<Bitmap, Canvas>>(4)
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val full = Rect(0, 0, outW, outH)

    init {
        val gridW = clip.cols * CELL_ASPECT
        val gridH = clip.rows.toFloat()
        val scale = max(outW / gridW, outH / gridH)
        cellH = scale
        cellW = scale * CELL_ASPECT
        offX = (outW - clip.cols * cellW) / 2f
        offY = (outH - clip.rows * cellH) / 2f
        paint.textSize = cellH * 0.92f
        baseline = -(paint.ascent() + paint.descent()) / 2f
        applySettings()
    }

    private fun applySettings() {
        val s = settings
        ramp = Looks.ramps[s.charset.coerceIn(0, Looks.ramps.lastIndex)].toCharArray()
        paletteColor = Looks.paletteColors[s.palette.coerceIn(0, Looks.paletteColors.lastIndex)]
    }

    private fun ensureGlowBuffers() {
        if (layer != null) return
        layer = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
        layerCanvas = Canvas(layer!!)
        var w = outW
        var h = outH
        repeat(4) {
            w = max(8, w / 2)
            h = max(8, h / 2)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            levels.add(b to Canvas(b))
        }
    }

    fun draw(canvas: Canvas, frameIndex: Int) {
        if (clip.frameCount == 0) return
        val frame = clip.frames[((frameIndex % clip.frameCount) + clip.frameCount) % clip.frameCount]
        val glow = settings.glow
        if (glow > 0.01f) {
            ensureGlowBuffers()
            val lc = layerCanvas!!
            lc.drawColor(bg)
            drawGlyphs(lc, frame)
            canvas.drawBitmap(layer!!, 0f, 0f, null)

            var src: Bitmap = layer!!
            for ((bmp, c) in levels) {
                c.drawColor(bg)
                c.drawBitmap(src, null, Rect(0, 0, bmp.width, bmp.height), filterPaint)
                src = bmp
            }
            glowPaint.alpha = (min(1f, glow) * 125).toInt()
            canvas.drawBitmap(levels[1].first, null, full, glowPaint)
            glowPaint.alpha = (min(1f, glow) * 220).toInt()
            canvas.drawBitmap(levels[3].first, null, full, glowPaint)
        } else {
            canvas.drawColor(bg)
            drawGlyphs(canvas, frame)
        }
    }

    private fun drawGlyphs(c: Canvas, f: ByteArray) {
        val s = settings
        val cols = clip.cols
        val rows = clip.rows
        val cells = clip.cells
        val rampSize = ramp.size
        val original = s.palette == Looks.PALETTE_ORIGINAL
        val spaceFirst = ramp[0] == ' '

        if (!original) {
            // Glyph density carries luminance. A single solid palette colour
            // lets Android draw an entire monospace row in one Canvas call.
            paint.color = paletteColor
            for (y in 0 until rows) {
                val cy = offY + y * cellH + cellH / 2f
                if (cy < -cellH || cy > outH + cellH) continue
                for (x in 0 until cols) {
                    val i = y * cols + x
                    var l = (f[i].toInt() and 255) / 255f
                    l = ((l - 0.5f) * s.contrast + 0.5f + s.brightness).coerceIn(0f, 1f)
                    if (s.invert) l = 1f - l
                    val k = (l * (rampSize - 1) + 0.5f).toInt()
                    rowChars[x] = if (k == 0 && spaceFirst) ' ' else ramp[k]
                }
                val centerX = offX + cols * cellW / 2f
                c.drawText(rowChars, 0, cols, centerX, cy + baseline, paint)
            }
            return
        }

        // Original-video colour needs per-cell RGB. Keep this slower path only
        // for the palette where every character genuinely has a different tint.
        for (y in 0 until rows) {
            val cy = offY + y * cellH + cellH / 2f
            if (cy < -cellH || cy > outH + cellH) continue
            val by = cy + baseline
            for (x in 0 until cols) {
                val i = y * cols + x
                var l = (f[i].toInt() and 255) / 255f
                l = ((l - 0.5f) * s.contrast + 0.5f + s.brightness).coerceIn(0f, 1f)
                if (s.invert) l = 1f - l
                val k = (l * (rampSize - 1) + 0.5f).toInt()
                if (k == 0 && spaceFirst) continue

                val r = f[cells + 3 * i].toInt() and 255
                val g = f[cells + 3 * i + 1].toInt() and 255
                val b = f[cells + 3 * i + 2].toInt() and 255
                val m = max(max(r, g), max(b, 48))
                val kk = (0.4f + 0.6f * l) * 255f / m
                paint.color = (0xFF shl 24) or
                    (min(255f, r * kk).toInt() shl 16) or
                    (min(255f, g * kk).toInt() shl 8) or
                    min(255f, b * kk).toInt()
                val cx = offX + x * cellW + cellW / 2f
                c.drawText(ramp, k, 1, cx, by, paint)
            }
        }
    }
}
