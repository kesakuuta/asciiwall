package dev.asciiwall

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Application get() = getApplication()
    private val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val initialStyle: RenderSettings = RenderSettings.fromJson(prefs.getString(PREF_STYLE, null)).let {
        if (GlyphPacks.selectedIds(it).all { id -> GlyphPacks.isInstalled(ctx, id) }) it else it.copy(glyphPackId = "english")
    }

    val demo: AsciiClip by lazy { Demo.clip() }

    var uri by mutableStateOf<Uri?>(null)
        private set
    var isPhoto by mutableStateOf(false)
        private set
    var clip by mutableStateOf<AsciiClip?>(null)
        private set
    var renderedParams by mutableStateOf<BuildParams?>(null)
        private set
    var params by mutableStateOf(BuildParams(cellAspect = GlyphPacks.cellAspect(initialStyle)))
        private set
    var style by mutableStateOf(initialStyle)
        private set
    var installedGlyphPacks by mutableStateOf(GlyphPacks.all.filter { GlyphPacks.isInstalled(ctx, it.id) }.map { it.id }.toSet())
        private set
    var glyphPackProgress by mutableStateOf<Map<String, Float?>>(emptyMap())
        private set
    var selectedPreset by mutableIntStateOf(-1)
        private set
    var savedPresets by mutableStateOf(loadSavedPresets())
        private set
    var scanProgress by mutableStateOf<Float?>(null)
        private set
    var exportProgress by mutableStateOf<Float?>(null)
        private set
    var scanSeconds by mutableStateOf<Float?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    private var scanToken = 0
    private var scanJob: Job? = null
    private var exportJob: Job? = null
    private var debounceJob: Job? = null

    val busy: Boolean get() = scanProgress != null || exportProgress != null
    val needsRender: Boolean get() = !isPhoto && uri != null && renderedParams != params

    fun updateStyle(s: RenderSettings) {
        style = s
        selectedPreset = -1
        prefs.edit().putString(PREF_STYLE, s.toJson()).apply()
        val nextAspect = GlyphPacks.cellAspect(s)
        if (nextAspect != params.cellAspect) {
            updateParams(params.copy(cellAspect = nextAspect))
        }
    }

    fun applyPreset(index: Int) {
        style = Looks.preset(index, style)
        selectedPreset = index
        prefs.edit().putString(PREF_STYLE, style.toJson()).apply()
    }


    fun downloadGlyphPack(id: String) {
        if (id == "english" || glyphPackProgress.containsKey(id)) return
        glyphPackProgress = glyphPackProgress + (id to 0f)
        viewModelScope.launch {
            try {
                GlyphPacks.download(ctx, id) { progress ->
                    viewModelScope.launch(Dispatchers.Main.immediate) {
                        glyphPackProgress = glyphPackProgress + (id to progress)
                    }
                }
                installedGlyphPacks = installedGlyphPacks + id
                message = "${GlyphPacks.get(id).name}: набор загружен"
            } catch (e: Throwable) {
                message = "Не удалось загрузить набор: ${e.message}"
            } finally {
                glyphPackProgress = glyphPackProgress - id
            }
        }
    }

    fun removeGlyphPack(id: String) {
        if (id == "english") return
        if (id in GlyphPacks.selectedIds(style)) {
            val remaining = GlyphPacks.selectedIds(style).filterNot { it == id }
            updateStyle(style.copy(glyphPackId = remaining.joinToString(",").ifBlank { "english" }))
        }
        GlyphPacks.delete(ctx, id)
        installedGlyphPacks = installedGlyphPacks - id
        message = "Набор удалён"
    }

    fun randomizeStyle() {
        updateStyle(Looks.randomPreset(style))
    }

    fun saveCurrentPreset() {
        val nextNumber = (savedPresets.mapNotNull {
            it.first.substringAfterLast(" ").toIntOrNull()
        }.maxOrNull() ?: 0) + 1
        val updated = (savedPresets + ("Мой стиль $nextNumber" to style)).takeLast(12)
        savedPresets = updated
        val array = JSONArray()
        updated.forEach { (name, settings) ->
            array.put(JSONObject().put("name", name).put("settings", JSONObject(settings.toJson())))
        }
        prefs.edit().putString(PREF_CUSTOM_PRESETS, array.toString()).apply()
        message = "Стиль сохранён в «Мои пресеты»"
    }

    fun applySavedPreset(index: Int) {
        val preset = savedPresets.getOrNull(index) ?: return
        if (GlyphPacks.selectedIds(preset.second).any { it !in installedGlyphPacks }) {
            message = "Сначала загрузите набор «${GlyphPacks.get(preset.second.glyphPackId).name}»"
            return
        }
        updateStyle(preset.second)
    }

    private fun loadSavedPresets(): List<Pair<String, RenderSettings>> {
        return try {
            val array = JSONArray(prefs.getString(PREF_CUSTOM_PRESETS, "[]"))
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val settings = item.optJSONObject("settings") ?: continue
                    add(item.optString("name", "Мой стиль") to RenderSettings.fromJson(settings.toString()))
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Меняет параметры. Видео пересчитывается только по явному нажатию «Рендер заново». */
    fun updateParams(p: BuildParams) {
        params = p
        if (uri == null || !isPhoto) return
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(350)
            scanPhoto()
        }
    }

    fun renderAgain() {
        if (uri == null || isPhoto || busy) return
        debounceJob?.cancel()
        scan()
    }

    fun pick(u: Uri) {
        uri = u
        renderedParams = null
        isPhoto = false
        debounceJob?.cancel()
        scan()
    }

    fun pickPhoto(u: Uri) {
        uri = u
        renderedParams = null
        isPhoto = true
        debounceJob?.cancel()
        scanPhoto()
    }

    private fun scanPhoto() {
        val u = uri ?: return
        val p = params
        scanJob?.cancel()
        val token = ++scanToken
        scanProgress = 0f
        scanJob = viewModelScope.launch {
            val started = System.nanoTime()
            try {
                clip = PhotoBuilder.build(ctx, u, p) { if (token == scanToken) scanProgress = it }
                renderedParams = p
                scanSeconds = (System.nanoTime() - started) / 1e9f
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = "Не удалось прочитать изображение: ${e.message}"
            } finally {
                if (token == scanToken) scanProgress = null
            }
        }
    }

    private fun scan() {
        val u = uri ?: return
        val p = params
        scanJob?.cancel()
        val token = ++scanToken
        scanProgress = 0f
        scanJob = viewModelScope.launch {
            val started = System.nanoTime()
            try {
                val r = ClipBuilder.build(ctx, u, p) { if (token == scanToken) scanProgress = it }
                clip = r.clip
                renderedParams = p
                scanSeconds = (System.nanoTime() - started) / 1e9f
                if (r.note != null) message = r.note
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = "Не удалось прочитать видео: ${e.message}"
            } finally {
                if (token == scanToken) scanProgress = null
            }
        }
    }

    /** Сохраняет клип и стиль для сервиса обоев. После этого UI открывает системный выбор обоев. */
    fun saveForWallpaper(onReady: () -> Unit) {
        val c = clip ?: return
        val s = style
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    c.save(File(ctx.filesDir, WALLPAPER_FILE))
                    prefs.edit().putString(PREF_WALL_STYLE, s.toJson()).apply()
                }
                onReady()
            } catch (e: Throwable) {
                message = "Не удалось сохранить обои: ${e.message}"
            }
        }
    }

    fun exportPng(shortSide: Int) {
        val c = clip ?: return
        val s = style
        exportProgress = 0f
        exportJob = viewModelScope.launch {
            val started = System.nanoTime()
            try {
                PngExporter.export(ctx, c, s, shortSide) { exportProgress = it }
                val sec = (System.nanoTime() - started) / 1e9f
                message = "PNG сохранён в Pictures/ASCII Wall (%.1f с)".format(sec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = "Ошибка экспорта: ${e.message}"
            } finally {
                exportProgress = null
            }
        }
    }

    fun exportMp4(withAudio: Boolean, shortSide: Int) {
        val c = clip ?: return
        val s = style
        val src = if (withAudio) uri else null
        exportProgress = 0f
        exportJob = viewModelScope.launch {
            val started = System.nanoTime()
            try {
                Mp4Exporter.export(ctx, c, s, src, shortSide) { exportProgress = it }
                val sec = (System.nanoTime() - started) / 1e9f
                message = "Сохранено в Movies/ASCII Wall (%.1f с)".format(sec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = "Ошибка экспорта: ${e.message}"
            } finally {
                exportProgress = null
            }
        }
    }

    fun cancelScan() {
        scanToken++
        scanJob?.cancel()
        scanProgress = null
    }

    fun cancelExport() {
        exportJob?.cancel()
    }
}
