package dev.asciiwall

/**
 * Rust JNI acceleration with deterministic Kotlin fallbacks for environments
 * where the Android Rust toolchain is not installed.
 */
object RustCore {
    val available: Boolean

    init {
        available = try {
            System.loadLibrary("asciiwall_native")
            nativeVersion() == ABI_VERSION
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun convertArgbToFrame(pixels: IntArray, cols: Int, rows: Int): ByteArray {
        require(pixels.size >= cols * rows)
        if (available) return nativeConvertArgbToFrame(pixels, cols, rows)
        val count = cols * rows
        return ByteArray(count * 4).also { frame ->
            for (i in 0 until count) {
                val c = pixels[i]
                val r = (c ushr 16) and 255
                val g = (c ushr 8) and 255
                val b = c and 255
                frame[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
                val rgb = count + i * 3
                frame[rgb] = r.toByte()
                frame[rgb + 1] = g.toByte()
                frame[rgb + 2] = b.toByte()
            }
        }
    }

    fun mapGlyphs(
        frame: ByteArray,
        ramp: String,
        contrast: Float,
        brightness: Float,
        invert: Boolean,
    ): CharArray {
        val count = frame.size / 4
        if (available) return nativeMapGlyphs(frame.copyOfRange(0, count), ramp, contrast, brightness, invert)
        val glyphs = ramp.toCharArray()
        if (glyphs.isEmpty()) return CharArray(count)
        val last = glyphs.lastIndex
        return CharArray(count) { i ->
            var level = (frame[i].toInt() and 255) / 255f
            level = ((level - 0.5f) * contrast + 0.5f + brightness).coerceIn(0f, 1f)
            if (invert) level = 1f - level
            glyphs[(level * last + 0.5f).toInt().coerceIn(0, last)]
        }
    }

    @JvmStatic private external fun nativeVersion(): Int
    @JvmStatic private external fun nativeConvertArgbToFrame(
        pixels: IntArray,
        cols: Int,
        rows: Int,
    ): ByteArray
    @JvmStatic private external fun nativeMapGlyphs(
        luma: ByteArray,
        ramp: String,
        contrast: Float,
        brightness: Float,
        invert: Boolean,
    ): CharArray

    private const val ABI_VERSION = 1
}
