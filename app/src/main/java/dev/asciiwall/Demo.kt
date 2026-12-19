package dev.asciiwall

import kotlin.math.sin
import kotlin.math.sqrt

/** Синтетическая «плазма» для пустого экрана: показывает, как выглядит результат, ещё до выбора видео. */
object Demo {
    fun clip(): AsciiClip {
        val cols = 60
        val rows = 80
        val n = cols * rows
        val count = 48
        val frames = ArrayList<ByteArray>(count)
        for (t in 0 until count) {
            val ph = t / count.toFloat() * (2f * Math.PI.toFloat())
            val f = ByteArray(n * 4)
            for (y in 0 until rows) {
                for (x in 0 until cols) {
                    val u = x / cols.toFloat() - 0.5f
                    val v = (y / rows.toFloat() - 0.5f) * 1.3f
                    val d = sqrt(u * u + v * v)
                    val a = sin(d * 18f - ph * 2f)
                    val b = sin(u * 9f + ph) * sin(v * 7f - ph)
                    val l = ((a * 0.6f + b * 0.4f) * 0.5f + 0.5f) * (1.15f - d * 1.2f)
                    val lum = (l.coerceIn(0f, 1f) * 255f).toInt()
                    val i = y * cols + x
                    f[i] = lum.toByte()
                    f[n + 3 * i] = lum.toByte()
                    f[n + 3 * i + 1] = lum.toByte()
                    f[n + 3 * i + 2] = lum.toByte()
                }
            }
            frames.add(f)
        }
        return AsciiClip(cols, rows, 16f, 0.5625f, frames)
    }
}
