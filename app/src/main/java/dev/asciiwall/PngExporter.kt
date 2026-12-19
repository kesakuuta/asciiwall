package dev.asciiwall

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Рендерит один ASCII-кадр в PNG и сохраняет в Pictures/ASCII Wall. */
object PngExporter {
    suspend fun export(
        ctx: Context,
        clip: AsciiClip,
        style: RenderSettings,
        shortSide: Int,
        onProgress: (Float) -> Unit,
    ): Uri = withContext(Dispatchers.Default) {
        coroutineContext.ensureActive()
        val (width, height) = Mp4Exporter.outputSize(clip.aspect, shortSide)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var uri: Uri? = null
        try {
            val canvas = Canvas(bitmap)
            run {
                val glyphPack = GlyphPacks.get(GlyphPacks.primaryId(style))
                AsciiRenderer(clip, style, width, height, glyphPack, GlyphPacks.typeface(ctx, glyphPack.id)).draw(canvas, 0)
            }
            coroutineContext.ensureActive()

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "ascii_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ASCII Wall")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = ctx.contentResolver
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("не удалось создать PNG в галерее")
            resolver.openOutputStream(uri!!, "w")?.use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    error("не удалось закодировать PNG")
                }
            } ?: error("не удалось открыть файл для записи")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri!!, ready, null, null)
            }
            onProgress(1f)
            uri!!
        } catch (t: Throwable) {
            uri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
            throw t
        } finally {
            bitmap.recycle()
        }
    }
}
