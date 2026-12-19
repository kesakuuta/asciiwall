package dev.asciiwall

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Application get() = getApplication()
    private val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val demo: AsciiClip by lazy { Demo.clip() }

    var uri by mutableStateOf<Uri?>(null)
        private set
    var isPhoto by mutableStateOf(false)
        private set
    var clip by mutableStateOf<AsciiClip?>(null)
        private set
    var params by mutableStateOf(BuildParams())
        private set
    var style by mutableStateOf(RenderSettings.fromJson(prefs.getString(PREF_STYLE, null)))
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

    fun updateStyle(s: RenderSettings) {
        style = s
        prefs.edit().putString(PREF_STYLE, s.toJson()).apply()
    }

    /** Параметры сканирования: после паузы 600 мс видео пересканируется само. */
    fun updateParams(p: BuildParams) {
        params = p
        if (uri == null) return
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(600)
            if (isPhoto) scanPhoto() else scan()
        }
    }

    fun pick(u: Uri) {
        uri = u
        isPhoto = false
        debounceJob?.cancel()
        scan()
    }

    fun pickPhoto(u: Uri) {
        uri = u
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
