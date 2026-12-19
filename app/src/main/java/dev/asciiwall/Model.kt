package dev.asciiwall

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

/** Ширина символа / высота символа в моноширинном шрифте. */
const val CELL_ASPECT = 0.55f

const val PREFS_NAME = "ascii_wall"
const val PREF_STYLE = "style"
const val PREF_WALL_STYLE = "wall_style"
const val PREF_CUSTOM_PRESETS = "custom_presets"
const val WALLPAPER_FILE = "wallpaper.asc"

enum class AspectMode(val label: String) {
    SOURCE("Как в видео"),
    PHONE("Экран телефона"),
    WIDE("16:9"),
}

/** Параметры «сканирования» видео. Меняются — нужно пересканировать. */
data class BuildParams(
    val cols: Int = 90,
    val fps: Int = 15,
    val seconds: Int = 12,
    val aspect: AspectMode = AspectMode.PHONE,
    val cellAspect: Float = CELL_ASPECT,
)

/** Параметры внешнего вида. Применяются мгновенно, без пересканирования. */
data class RenderSettings(
    val charset: Int = 0,
    val palette: Int = 1,
    val contrast: Float = 1.2f,
    val brightness: Float = 0f,
    val invert: Boolean = false,
    val glow: Float = 0.5f,
    val glyphPackId: String = "english",
    val customGlyphs: String = "",
) {
    fun toJson(): String = JSONObject()
        .put("charset", charset)
        .put("palette", palette)
        .put("contrast", contrast.toDouble())
        .put("brightness", brightness.toDouble())
        .put("invert", invert)
        .put("glow", glow.toDouble())
        .put("glyphPackId", glyphPackId)
        .put("customGlyphs", customGlyphs)
        .toString()

    companion object {
        fun fromJson(s: String?): RenderSettings {
            if (s.isNullOrBlank()) return RenderSettings()
            return try {
                val j = JSONObject(s)
                val d = RenderSettings()
                RenderSettings(
                    charset = j.optInt("charset", d.charset).coerceIn(0, Looks.ramps.lastIndex),
                    palette = j.optInt("palette", d.palette).coerceIn(0, Looks.paletteNames.lastIndex),
                    contrast = j.optDouble("contrast", d.contrast.toDouble()).toFloat(),
                    brightness = j.optDouble("brightness", d.brightness.toDouble()).toFloat(),
                    invert = j.optBoolean("invert", d.invert),
                    glow = j.optDouble("glow", d.glow.toDouble()).toFloat(),
                    glyphPackId = j.optString("glyphPackId", d.glyphPackId).split(',')
                        .map { it.trim() }
                        .filter { id -> GlyphPacks.all.any { it.id == id } }
                        .distinct()
                        .joinToString(",")
                        .ifBlank { "english" },
                    customGlyphs = GlyphPacks.splitGraphemes(j.optString("customGlyphs", d.customGlyphs)).filter { it in GlyphPacks.splitGraphemes(GlyphPacks.SYMBOL_GLYPHS) }.joinToString(""),
                )
            } catch (e: Exception) {
                RenderSettings()
            }
        }
    }
}

object Looks {
    val charsetNames = listOf("Классика", "Плотный", "Блоки", "Минимум", "Бинарный")
    val ramps = listOf(
        " .:-=+*#%@",
        " .'`^\",:;Il!i><~+_-?][}{1)(|\\/tfjrxnuvczXYUJCLQ0OZmwqpdbkhao*#MW&8%B@\$",
        " ░▒▓█",
        " .oO@",
        " 01",
    )

    const val BLOCKS_INDEX = 2
    val paletteNames = listOf("Белый", "Фосфор", "Янтарь", "Лёд", "Цвет исходника")
    const val PALETTE_ORIGINAL = 4
    // Android-friendly presets built only from effects supported by the renderer.
    val presetNames = listOf(
        "xand0dev", "Reference", "Blood", "Chrome", "Matrix",
        "Red rain", "Echo", "Pixel terminal", "Thermal", "Braille",
        "Halftone", "Newspaper", "Terminal", "Amber CRT", "Ice",
        "Neon", "Ghost", "Blocks", "Binary", "Dense 4K",
    )

    fun preset(index: Int, current: RenderSettings): RenderSettings {
        val base = current.copy(brightness = 0f, invert = false)
        return when (index.coerceIn(presetNames.indices)) {
            0 -> base.copy(charset = 1, palette = 1, contrast = 1.55f, glow = 0.75f)
            1 -> base.copy(charset = 0, palette = 1, contrast = 1.2f, glow = 0.5f)
            2 -> base.copy(charset = 1, palette = 2, contrast = 1.75f, brightness = -0.04f, glow = 0.9f)
            3 -> base.copy(charset = 1, palette = 0, contrast = 1.8f, brightness = -0.08f, glow = 0.35f)
            4 -> base.copy(charset = 4, palette = 1, contrast = 1.45f, glow = 0.8f)
            5 -> base.copy(charset = 1, palette = 2, contrast = 1.4f, glow = 0.85f)
            6 -> base.copy(charset = 1, palette = 4, contrast = 1.35f, glow = 1f)
            7 -> base.copy(charset = 0, palette = 1, contrast = 1.3f, glow = 0.65f)
            8 -> base.copy(charset = 3, palette = 2, contrast = 1.55f, glow = 0.6f)
            9 -> base.copy(charset = 3, palette = 0, contrast = 1.3f, invert = true, glow = 0f)
            10 -> base.copy(charset = 3, palette = 0, contrast = 1.45f, invert = true, glow = 0f)
            11 -> base.copy(charset = 1, palette = 0, contrast = 1.5f, invert = true, glow = 0f)
            12 -> base.copy(charset = 0, palette = 0, contrast = 1.2f, glow = 0.15f)
            13 -> base.copy(charset = 0, palette = 2, contrast = 1.35f, glow = 0.7f)
            14 -> base.copy(charset = 1, palette = 3, contrast = 1.45f, glow = 0.85f)
            15 -> base.copy(charset = 1, palette = 2, contrast = 1.6f, glow = 1f)
            16 -> base.copy(charset = 0, palette = 3, contrast = 1.2f, brightness = 0.08f, glow = 0.6f)
            17 -> base.copy(charset = 2, palette = 0, contrast = 1.3f, glow = 0.25f)
            18 -> base.copy(charset = 4, palette = 3, contrast = 1.55f, glow = 0.55f)
            else -> base.copy(charset = 1, palette = 4, contrast = 1.65f, glow = 0.4f)
        }
    }

    fun randomPreset(current: RenderSettings): RenderSettings =
        preset(Random.nextInt(presetNames.size), current)

    val paletteColors = intArrayOf(
        0xFFE8EAE6.toInt(),
        0xFF6BF2A0.toInt(),
        0xFFFFB454.toInt(),
        0xFF8FD3FF.toInt(),
        0xFFFFFFFF.toInt(),
    )
}

/**
 * Последовательность ASCII-кадров. Кадр = [яркость: cells байт][RGB: cells*3 байт].
 * Символы и цвета выбираются уже при отрисовке, поэтому стиль можно менять на лету.
 */
class AsciiClip(
    val cols: Int,
    val rows: Int,
    val fps: Float,
    val aspect: Float,
    val frames: List<ByteArray>,
) {
    val cells: Int get() = cols * rows
    val frameCount: Int get() = frames.size
    val durationUs: Long get() = (frameCount * 1_000_000.0 / fps).toLong()

    /**
     * Лёгкая версия клипа только для экрана предпросмотра.
     * Кадры уменьшаются лениво и кэшируется только последний, поэтому не дублируем
     * гигабайты видеобуфера в памяти. Экспорт и обои используют исходный клип.
     */
    fun preview(targetCols: Int = 64): AsciiClip {
        val target = targetCols.coerceIn(16, 96)
        if (target == cols) return this
        val targetRows = (rows * target.toFloat() / cols).toInt().coerceAtLeast(1)
        val targetCells = target * targetRows
        val sourceCells = cells
        val reducedFrames = object : AbstractList<ByteArray>() {
            private var cachedIndex = -1
            private var cachedFrame: ByteArray? = null

            override val size: Int get() = frames.size

            override fun get(index: Int): ByteArray {
                if (index !in indices) throw IndexOutOfBoundsException(index)
                if (cachedIndex == index) return cachedFrame!!
                val source = frames[index]
                val result = ByteArray(targetCells * 4)
                for (y in 0 until targetRows) {
                    val sourceY = (((y + 0.5f) * rows) / targetRows).toInt().coerceIn(0, rows - 1)
                    for (x in 0 until target) {
                        val sourceX = (((x + 0.5f) * cols) / target).toInt().coerceIn(0, cols - 1)
                        val srcIndex = sourceY * cols + sourceX
                        val dstIndex = y * target + x
                        result[dstIndex] = source[srcIndex]
                        System.arraycopy(source, sourceCells + srcIndex * 3, result, targetCells + dstIndex * 3, 3)
                    }
                }
                cachedIndex = index
                cachedFrame = result
                return result
            }
        }
        return AsciiClip(target, targetRows, fps, aspect, reducedFrames)
    }

    fun save(file: File) {
        val tmp = File(file.path + ".tmp")
        val gz = object : GZIPOutputStream(FileOutputStream(tmp), 1 shl 16) {
            init { def.setLevel(Deflater.BEST_SPEED) }
        }
        DataOutputStream(BufferedOutputStream(gz, 1 shl 16)).use { o ->
            o.writeInt(MAGIC)
            o.writeInt(cols)
            o.writeInt(rows)
            o.writeInt(frames.size)
            o.writeFloat(fps)
            o.writeFloat(aspect)
            for (f in frames) o.write(f)
        }
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    companion object {
        private const val MAGIC = 0x41534331

        fun load(file: File): AsciiClip? {
            if (!file.exists()) return null
            return try {
                DataInputStream(BufferedInputStream(GZIPInputStream(FileInputStream(file), 1 shl 16))).use { i ->
                    if (i.readInt() != MAGIC) return null
                    val cols = i.readInt()
                    val rows = i.readInt()
                    val count = i.readInt()
                    val fps = i.readFloat()
                    val aspect = i.readFloat()
                    val size = cols * rows * 4
                    val frames = ArrayList<ByteArray>(count)
                    repeat(count) {
                        val b = ByteArray(size)
                        i.readFully(b)
                        frames.add(b)
                    }
                    AsciiClip(cols, rows, fps, aspect, frames)
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}
