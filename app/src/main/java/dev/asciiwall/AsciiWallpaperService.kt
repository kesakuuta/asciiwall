package dev.asciiwall

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File
import kotlin.math.min

/** Живые обои: крутят сохранённый ASCII-клип по кругу, пока экран виден. */
class AsciiWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = AsciiEngine()

    private inner class AsciiEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var clip: AsciiClip? = null
        private var renderer: AsciiRenderer? = null
        private var loadedStamp = -1L
        private var loading = false
        private var w = 0
        private var h = 0
        private var frame = 0
        private var visible = false
        private var scaled = false
        private var hw = true

        private val tick = object : Runnable {
            override fun run() {
                drawFrame()
                if (visible) {
                    val fps = clip?.fps ?: 15f
                    handler.postDelayed(this, (1000f / fps).toLong())
                }
            }
        }

        private fun style(): RenderSettings {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return RenderSettings.fromJson(prefs.getString(PREF_WALL_STYLE, null))
        }

        private fun rebuildRenderer() {
            val c = clip
            if (c == null || w <= 0 || h <= 0) {
                renderer = null
                return
            }
            renderer = AsciiRenderer(c, style(), w, h)
            frame = 0
        }

        private fun reload() {
            val file = File(filesDir, WALLPAPER_FILE)
            val stamp = if (file.exists()) file.lastModified() else -1L
            if (stamp == loadedStamp) {
                renderer?.settings = style()
                return
            }
            if (loading) return
            loading = true
            Thread {
                val c = AsciiClip.load(file)
                handler.post {
                    loading = false
                    loadedStamp = stamp
                    clip = c
                    rebuildRenderer()
                    if (visible) {
                        handler.removeCallbacks(tick)
                        handler.post(tick)
                    }
                }
            }.start()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            reload()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            // Рисуем в уменьшенном буфере — экономит батарею, система растянет сама.
            val shortSide = min(width, height)
            if (!scaled && shortSide > 800) {
                scaled = true
                val s = 720f / shortSide
                holder.setFixedSize((width * s).toInt(), (height * s).toInt())
                return
            }
            w = width
            h = height
            rebuildRenderer()
            drawFrame()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(tick)
            if (visible) {
                reload()
                handler.post(tick)
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(tick)
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(tick)
            super.onDestroy()
        }

        private fun drawFrame() {
            val r = renderer ?: return
            val c = clip ?: return
            val holder = surfaceHolder
            val canvas = try {
                if (hw) holder.surface.lockHardwareCanvas() else holder.lockCanvas()
            } catch (e: Exception) {
                hw = false
                try { holder.lockCanvas() } catch (e2: Exception) { null }
            } ?: return
            try {
                r.draw(canvas, frame)
            } finally {
                if (hw) holder.surface.unlockCanvasAndPost(canvas) else holder.unlockCanvasAndPost(canvas)
            }
            frame = (frame + 1) % c.frameCount
        }
    }
}
