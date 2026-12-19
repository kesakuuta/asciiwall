package dev.asciiwall

import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Live wallpaper renderer. Rendering stays off the app/UI thread and never
 * resizes the framework-owned Surface.
 */
class AsciiWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = AsciiEngine()

    private inner class AsciiEngine : Engine() {
        private val renderThread = HandlerThread(
            "ascii-wallpaper-render",
            Process.THREAD_PRIORITY_DISPLAY,
        ).apply { start() }
        private val renderHandler = Handler(renderThread.looper)

        @Volatile private var visible = false
        @Volatile private var surfaceReady = false
        @Volatile private var surfaceWidth = 0
        @Volatile private var surfaceHeight = 0

        // These fields are owned exclusively by renderThread.
        private var clip: AsciiClip? = null
        private var renderer: AsciiRenderer? = null
        private var loadedStamp = Long.MIN_VALUE
        private var loading = false
        private var renderWidth = 0
        private var renderHeight = 0
        private var frame = 0
        private var playbackStartNs = 0L
        private var nextFrameAtNs = 0L

        private val tick = object : Runnable {
            override fun run() {
                if (!visible || !surfaceReady) return
                drawFrame()

                val current = clip
                if (visible && surfaceReady && current != null && current.frameCount > 1) {
                    val fps = current.fps.coerceIn(1f, MAX_WALLPAPER_FPS.toFloat())
                    val intervalNs = (1_000_000_000.0 / fps).toLong().coerceAtLeast(1L)
                    val nowNs = SystemClock.elapsedRealtimeNanos()
                    if (nextFrameAtNs == 0L || nowNs - nextFrameAtNs > intervalNs * 2) {
                        nextFrameAtNs = nowNs + intervalNs
                    } else {
                        nextFrameAtNs += intervalNs
                    }
                    // Handler uses millisecond deadlines. Rounding up avoids
                    // scheduling earlier than the intended 60/120 Hz deadline.
                    val delayMs = ((nextFrameAtNs - SystemClock.elapsedRealtimeNanos())
                        .coerceAtLeast(0L) + 999_999L) / 1_000_000L
                    renderHandler.postDelayed(this, delayMs)
                }
            }
        }

        private fun style(): RenderSettings {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return RenderSettings.fromJson(prefs.getString(PREF_WALL_STYLE, null))
        }

        private fun rebuildRenderer() {
            val c = clip
            val width = surfaceWidth
            val height = surfaceHeight
            if (c == null || width <= 0 || height <= 0) {
                renderer = null
                return
            }

            val shortSide = min(width, height)
            val scale = if (shortSide > MAX_RENDER_SHORT_SIDE) {
                MAX_RENDER_SHORT_SIDE.toFloat() / shortSide
            } else {
                1f
            }
            renderWidth = max(1, (width * scale).toInt())
            renderHeight = max(1, (height * scale).toInt())
            val currentStyle = style()
            val glyphPack = GlyphPacks.get(GlyphPacks.primaryId(currentStyle))
            renderer = AsciiRenderer(c, currentStyle, renderWidth, renderHeight, glyphPack, GlyphPacks.typeface(this@AsciiWallpaperService, glyphPack.id))
            frame = 0
        }

        private fun reload() {
            val file = File(filesDir, WALLPAPER_FILE)
            val stamp = if (file.exists()) file.lastModified() else -1L
            if (stamp == loadedStamp) {
                val currentStyle = style()
                val oldStyle = renderer?.settings
                if (oldStyle == null ||
                    oldStyle.glyphPackId != currentStyle.glyphPackId ||
                    GlyphPacks.cellAspect(oldStyle) != GlyphPacks.cellAspect(currentStyle)
                ) {
                    rebuildRenderer()
                } else {
                    renderer?.settings = currentStyle
                }
                return
            }
            if (loading) return
            loading = true
            Thread({
                val loaded = try {
                    AsciiClip.load(file)
                } catch (t: Throwable) {
                    Log.e(TAG, "Unable to load saved ASCII clip", t)
                    null
                }
                renderHandler.post {
                    loading = false
                    loadedStamp = stamp
                    clip = loaded
                    rebuildRenderer()
                    if (visible && surfaceReady) restartLoop()
                    if (loaded == null) {
                        Log.e(TAG, "No valid wallpaper clip found at ${file.absolutePath}")
                    }
                }
            }, "ascii-wallpaper-load").start()
        }

        private fun restartLoop() {
            renderHandler.removeCallbacks(tick)
            nextFrameAtNs = 0L
            playbackStartNs = SystemClock.elapsedRealtimeNanos()
            if (visible && surfaceReady) renderHandler.post(tick)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            surfaceReady = true
            renderHandler.post {
                reload()
                rebuildRenderer()
                restartLoop()
            }
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceWidth = width
            surfaceHeight = height
            renderHandler.post {
                rebuildRenderer()
                restartLoop()
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            renderHandler.post {
                if (visible) {
                    reload()
                    restartLoop()
                } else {
                    renderHandler.removeCallbacks(tick)
                    nextFrameAtNs = 0L
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
            renderHandler.post {
                renderHandler.removeCallbacks(tick)
                nextFrameAtNs = 0L
            }
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            surfaceReady = false
            renderHandler.removeCallbacksAndMessages(null)
            renderThread.quitSafely()
            super.onDestroy()
        }

        private fun drawFrame() {
            val r = renderer ?: return
            val c = clip ?: return
            if (c.frameCount <= 0 || renderWidth <= 0 || renderHeight <= 0) return

            // Derive the frame from elapsed time instead of incrementing by one.
            // Slow frames are skipped rather than making the wallpaper drift behind real time.
            val elapsedNs = (SystemClock.elapsedRealtimeNanos() - playbackStartNs).coerceAtLeast(0L)
            frame = ((elapsedNs.toDouble() * c.fps / 1_000_000_000.0).toLong() % c.frameCount).toInt()

            var canvas: Canvas? = null
            try {
                canvas = surfaceHolder.lockCanvas() ?: return
                val save = canvas.save()
                canvas.scale(
                    canvas.width.toFloat() / renderWidth,
                    canvas.height.toFloat() / renderHeight,
                )
                r.draw(canvas, frame)
                canvas.restoreToCount(save)
            } catch (t: Throwable) {
                Log.e(TAG, "Wallpaper frame rendering failed", t)
            } finally {
                if (canvas != null) {
                    try {
                        surfaceHolder.unlockCanvasAndPost(canvas)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Unable to post wallpaper frame", t)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "AsciiWallpaper"
        private const val MAX_RENDER_SHORT_SIDE = 540
        private const val MAX_WALLPAPER_FPS = 120
    }
}
