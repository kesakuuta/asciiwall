package dev.asciiwall

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min

/**
 * Рисует кадр AsciiClip на любом Canvas (превью, обои, MP4-кодер).
 * Сетка масштабируется «cover»: если соотношение сторон холста другое, края обрезаются.
 *
 * Свечение считается прямо по сетке ячеек (два маленьких bitmap'а, которые растягиваются
 * с билинейной фильтрацией и складываются режимом ADD), поэтому не нужен ни полноразмерный
 * буфер, ни каскад уменьшений. На аппаратном Canvas кадр рисуется на GPU.
 */
class AsciiRenderer(
    private val clip: AsciiClip,
    settings: RenderSettings,
    private val outW: Int,
    private val outH: Int,
    private val glyphPack: GlyphPack = GlyphPacks.get(settings.glyphPackId),
    glyphTypeface: Typeface = Typeface.MONOSPACE,
) {
    private val bg = 0xFF050706.toInt()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = glyphTypeface
        textAlign = Paint.Align.CENTER
    }
    private val rectPaint = Paint()

    private val cellH: Float
    private val cellW: Float
    private val offX: Float
    private val offY: Float
    private val baseline: Float

    private var ramp: List<String> = listOf(" ")
    private var blocks = false
    private val lut = IntArray(256)

    var settings: RenderSettings = settings
        set(value) {
            if (value == field) return
            field = value
            applySettings()
        }

    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    private inner class Glow(private val div: Int, private val gain: Float) {
        val gw = max(2, (clip.cols + div - 1) / div)
        val gh = max(2, (clip.rows + div - 1) / div)
        private val acc = FloatArray(gw * gh * 3)
        private val px = IntArray(gw * gh)
        private val bmp: Bitmap = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        private val dst = RectF(
            offX, offY,
            offX + gw * div * cellW, offY + gh * div * cellH,
        )

        fun clear() = acc.fill(0f)

        fun add(x: Int, y: Int, color: Int, w: Float) {
            val i = ((y / div) * gw + x / div) * 3
            acc[i] += ((color shr 16) and 255) * w
            acc[i + 1] += ((color shr 8) and 255) * w
            acc[i + 2] += (color and 255) * w
        }

        fun flush(canvas: Canvas, alpha: Float) {
            val norm = gain / (div * div)
            for (i in 0 until gw * gh) {
                val r = min(255, (acc[i * 3] * norm).toInt())
                val g = min(255, (acc[i * 3 + 1] * norm).toInt())
                val b = min(255, (acc[i * 3 + 2] * norm).toInt())
                px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            bmp.setPixels(px, 0, gw, 0, 0, gw, gh)
            glowPaint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            canvas.drawBitmap(bmp, null, dst, glowPaint)
        }
    }

    private var tight: Glow? = null
    private var wide: Glow? = null

    init {
        val gridW = clip.cols * glyphPack.cellAspect
        val gridH = clip.rows.toFloat()
        val scale = max(outW / gridW, outH / gridH)
        cellH = scale
        cellW = scale * glyphPack.cellAspect
        offX = (outW - clip.cols * cellW) / 2f
        offY = (outH - clip.rows * cellH) / 2f
        paint.textSize = cellH * 0.92f
        baseline = -(paint.ascent() + paint.descent()) / 2f
        applySettings()
    }

    private fun applySettings() {
        val s = settings
        val idx = s.charset.coerceIn(0, Looks.ramps.lastIndex)
        ramp = if (glyphPack.id == "english") Looks.ramps[idx].map { it.toString() } else glyphPack.glyphs
        blocks = glyphPack.id == "english" && idx == Looks.BLOCKS_INDEX
        val base = Looks.paletteColors[s.palette.coerceIn(0, Looks.paletteColors.lastIndex)]
        val br = (base shr 16) and 255
        val bgc = (base shr 8) and 255
        val bb = base and 255
        for (i in 0..255) {
            val k = 0.5f + 0.5f * (i / 255f)
            lut[i] = (0xFF shl 24) or
                ((br * k).toInt() shl 16) or
                ((bgc * k).toInt() shl 8) or
                (bb * k).toInt()
        }
    }

    fun draw(canvas: Canvas, frameIndex: Int) {
        val n = clip.frameCount
        val frame = clip.frames[((frameIndex % n) + n) % n]
        val glow = settings.glow
        val useGlow = glow > 0.01f
        if (useGlow && tight == null) {
            tight = Glow(2, 1.0f)
            wide = Glow(6, 1.8f)
        }
        canvas.drawColor(bg)
        if (useGlow) {
            tight!!.clear()
            wide!!.clear()
        }
        drawGlyphs(canvas, frame, useGlow)
        if (useGlow) {
            wide!!.flush(canvas, glow * 0.85f)
            tight!!.flush(canvas, glow * 0.35f)
        }
    }

    private fun drawGlyphs(c: Canvas, f: ByteArray, useGlow: Boolean) {
        val s = settings
        val cols = clip.cols
        val rows = clip.rows
        val cells = clip.cells
        val n = ramp.size
        val original = s.palette == Looks.PALETTE_ORIGINAL
        val spaceFirst = ramp.firstOrNull() == " " || ramp.firstOrNull() == "　"
        val tg = tight
        val wg = wide

        for (y in 0 until rows) {
            val cy = offY + y * cellH + cellH / 2f
            if (cy < -cellH || cy > outH + cellH) continue
            val by = cy + baseline
            for (x in 0 until cols) {
                val cx = offX + x * cellW + cellW / 2f
                if (cx < -cellW || cx > outW + cellW) continue
                val i = y * cols + x
                var l = (f[i].toInt() and 255) / 255f
                l = ((l - 0.5f) * s.contrast + 0.5f + s.brightness).coerceIn(0f, 1f)
                if (s.invert) l = 1f - l
                val k = (l * (n - 1) + 0.5f).toInt()
                if (k == 0 && spaceFirst) continue

                val color: Int
                if (original) {
                    val r = f[cells + 3 * i].toInt() and 255
                    val g = f[cells + 3 * i + 1].toInt() and 255
                    val b = f[cells + 3 * i + 2].toInt() and 255
                    val m = max(max(r, g), max(b, 48))
                    val kk = (0.4f + 0.6f * l) * 255f / m
                    color = (0xFF shl 24) or
                        (min(255f, r * kk).toInt() shl 16) or
                        (min(255f, g * kk).toInt() shl 8) or
                        min(255f, b * kk).toInt()
                } else {
                    color = lut[(l * 255f).toInt()]
                }

                if (blocks) {
                    // Блочные символы рисуем прямоугольниками: шрифт их не всегда содержит.
                    val a = (k * 255 / (n - 1))
                    rectPaint.color = (color and 0x00FFFFFF) or (a shl 24)
                    c.drawRect(cx - cellW / 2f, cy - cellH / 2f, cx + cellW / 2f, cy + cellH / 2f, rectPaint)
                } else {
                    paint.color = color
                    c.drawText(ramp[k], cx, by, paint)
                }

                if (useGlow) {
                    val w = l * l
                    tg!!.add(x, y, color, w)
                    wg!!.add(x, y, color, w)
                }
            }
        }
    }
}
