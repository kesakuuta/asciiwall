package dev.asciiwall

import android.content.Context
import android.graphics.Typeface
import android.icu.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class GlyphPack(
    val id: String,
    val name: String,
    val detail: String,
    val cellAspect: Float,
    val glyphs: List<String>,
    val fontUrl: String? = null,
) {
    val isDownloadable: Boolean get() = fontUrl != null
}

object GlyphPacks {
    const val SYMBOL_GLYPHS = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

    fun splitGraphemes(value: String): List<String> {
        val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(value)
        val result = ArrayList<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            val glyph = value.substring(start, end)
            if (glyph != "\n" && glyph != "\r" && glyph != "\t") result.add(glyph)
            start = end
            end = iterator.next()
        }
        return result
    }

    fun mergeGlyphs(current: String, additions: String): String {
        val merged = (splitGraphemes(current) + splitGraphemes(additions)).distinct()
        return merged.take(500).joinToString("")
    }

    fun toggleGlyph(current: String, glyph: String): String {
        val selected = splitGraphemes(current).toMutableList()
        if (glyph in selected) selected.removeAll { it == glyph } else selected.add(glyph)
        return selected.take(500).joinToString("")
    }

    fun selectedIds(settings: RenderSettings): List<String> =
        settings.glyphPackId.split(',').map { it.trim() }
            .filter { id -> all.any { it.id == id } }.distinct()
            .ifEmpty { listOf("english") }

    fun primaryId(settings: RenderSettings): String =
        selectedIds(settings).firstOrNull { it != "english" && it != "symbols" } ?: "english"

    fun glyphsFor(settings: RenderSettings): List<String> {
        val combined = selectedIds(settings).flatMap { id ->
            if (id == "english") splitGraphemes(Looks.ramps[settings.charset.coerceIn(0, Looks.ramps.lastIndex)])
            else get(id).glyphs
        }.distinct()
        return if (combined.firstOrNull() == " " || combined.firstOrNull() == "　") combined
        else listOf(" ") + combined
    }

    fun cellAspect(settings: RenderSettings): Float =
        if (selectedIds(settings).any { it == "japanese" || it == "chinese-simplified" }) 1f else CELL_ASPECT

    val all = listOf(
        GlyphPack(
            id = "english",
            name = "English",
            detail = "ASCII · встроенный набор",
            cellAspect = CELL_ASPECT,
            glyphs = emptyList(),
        ),
        GlyphPack(
            id = "symbols",
            name = "Пунктуация и знаки",
            detail = "() [] {} <> : ; и остальные ASCII-символы",
            cellAspect = CELL_ASPECT,
            glyphs = splitGraphemes(SYMBOL_GLYPHS),
        ),
        GlyphPack(
            id = "japanese",
            name = "日本語 · Japanese",
            detail = "Kana + common kanji · Noto Sans JP · SIL OFL 1.1",
            cellAspect = 1f,
            glyphs = "　・、。ー丨丶乙くしついのへとりるんかきさちにみこたてはまやあおわめぬねれ日月木本田由申目白中東京漢字愛夢龍鬱鑑議".map { it.toString() },
            fontUrl = "https://raw.githubusercontent.com/google/fonts/main/ofl/notosansjp/NotoSansJP%5Bwght%5D.ttf",
        ),
        GlyphPack(
            id = "chinese-simplified",
            name = "简体中文 · Chinese",
            detail = "Common simplified Han · Noto Sans SC · SIL OFL 1.1",
            cellAspect = 1f,
            glyphs = "　丶一乙二十丁厂七卜人入八九几儿了力乃又三干于亏士工土才大丈与万上小口山巾千乞川亿个夕久么勺凡丸及中文天地日月水火木林森国学密繁體藝觀鬱鑑".map { it.toString() },
            fontUrl = "https://raw.githubusercontent.com/google/fonts/main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf",
        ),
    )

    fun get(id: String): GlyphPack =
        all.firstOrNull { it.id == id || it.id == id.substringBefore(',') } ?: all.first()

    fun fontFile(context: Context, id: String): File =
        File(File(context.filesDir, "glyph-packs/$id"), "font.ttf")

    fun isInstalled(context: Context, id: String): Boolean =
        id == "english" || id == "symbols" || fontFile(context, id).let { it.isFile && it.length() > 1024L }

    fun typeface(context: Context, id: String): Typeface {
        if (id == "english") return Typeface.MONOSPACE
        val file = fontFile(context, id)
        return if (file.isFile && file.length() > 1024L) {
            try { Typeface.createFromFile(file) } catch (_: Throwable) { Typeface.DEFAULT }
        } else {
            Typeface.DEFAULT
        }
    }

    suspend fun download(
        context: Context,
        id: String,
        onProgress: (Float?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val pack = get(id)
        val url = pack.fontUrl ?: error("этот набор уже встроен")
        val target = fontFile(context, id)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "font.ttf.part")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ASCII-Wall/1.0")
            }
            connection.connect()
            check(connection.responseCode in 200..299) {
                "сервер вернул HTTP ${connection.responseCode}"
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        onProgress(if (total > 0) (copied.toFloat() / total).coerceIn(0f, 0.99f) else null)
                    }
                }
            }
            // Reject HTML/error pages and truncated responses before replacing a working font.
            val header = ByteArray(4)
            temp.inputStream().use { check(it.read(header) == 4) { "файл шрифта пустой" } }
            val valid = (header[0] == 0.toByte() && header[1] == 1.toByte() &&
                header[2] == 0.toByte() && header[3] == 0.toByte()) ||
                String(header, Charsets.US_ASCII) == "OTTO"
            check(valid && temp.length() > 100_000L) { "загруженный файл не похож на TTF/OTF" }
            // Ask Android's font parser to validate the complete file before replacing a working install.
            Typeface.createFromFile(temp)
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            onProgress(1f)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        } finally {
            connection?.disconnect()
        }
    }

    fun delete(context: Context, id: String) {
        if (id == "english") return
        File(context.filesDir, "glyph-packs/$id").deleteRecursively()
    }
}
