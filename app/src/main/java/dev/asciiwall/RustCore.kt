package dev.asciiwall

/**
 * Optional Rust acceleration layer. The app keeps a Kotlin fallback so debug
 * builds remain usable on machines without the Rust Android toolchain.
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
        return if (available) {
            nativeConvertArgbToFrame(pixels, cols, rows)
        } else {
            val count = cols * rows
            ByteArray(count * 4).also { frame ->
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
    }

    @JvmStatic private external fun nativeVersion(): Int
    @JvmStatic private external fun nativeConvertArgbToFrame(
        pixels: IntArray,
        cols: Int,
        rows: Int,
    ): ByteArray

    private const val ABI_VERSION = 1
}
