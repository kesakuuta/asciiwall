package dev.asciiwall

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.roundToInt

object Mp4Exporter {

    /** Размер выходного видео: кратен 16, короткая сторона ≈ shortSide. */
    fun outputSize(aspect: Float, shortSide: Int): Pair<Int, Int> {
        var w: Int
        var h: Int
        if (aspect <= 1f) {
            w = shortSide
            h = (shortSide / aspect).roundToInt()
        } else {
            h = shortSide
            w = (shortSide * aspect).roundToInt()
        }
        w = (w / 16 * 16).coerceAtLeast(16)
        h = (h / 16 * 16).coerceAtLeast(16)
        return w to h
    }

    /**
     * Кодирует клип в H.264 MP4 и кладёт в Movies/ASCII Wall.
     * Если передан audioSrc — копирует AAC-дорожку из исходного видео (без перекодирования).
     */
    suspend fun export(
        ctx: Context,
        clip: AsciiClip,
        style: RenderSettings,
        audioSrc: Uri?,
        shortSide: Int,
        onProgress: (Float) -> Unit,
    ): Uri = withContext(Dispatchers.Default) {
        val (w, h) = outputSize(clip.aspect, shortSide)
        val fps = clip.fps.roundToInt().coerceAtLeast(1)

        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ascii_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ASCII Wall")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("не удалось создать файл в галерее")

        var pfd: ParcelFileDescriptor? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var extractor: MediaExtractor? = null
        var muxerStarted = false

        try {
            val fd = resolver.openFileDescriptor(uri, "rw") ?: error("нет доступа к файлу")
            pfd = fd
            val mux = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux

            // Аудио: только AAC, его mp4-контейнер принимает как есть.
            var audioFormat: MediaFormat? = null
            var audioIndexInSrc = -1
            if (audioSrc != null) {
                try {
                    val ex = MediaExtractor()
                    ex.setDataSource(ctx, audioSrc, null)
                    extractor = ex
                    for (i in 0 until ex.trackCount) {
                        val f = ex.getTrackFormat(i)
                        if (f.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm") {
                            audioFormat = f
                            audioIndexInSrc = i
                            break
                        }
                    }
                    if (audioFormat == null) {
                        ex.release()
                        extractor = null
                    }
                } catch (e: Exception) {
                    extractor?.release()
                    extractor = null
                }
            }

            val aFormat: MediaFormat? = audioFormat
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, (w * h * fps * 0.2).toInt().coerceAtLeast(2_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            // Офлайн-кодирование: просим кодер работать на максимальной скорости, а не «в реальном времени».
            // Не все устройства принимают эти ключи, поэтому при отказе настраиваем без них.
            fun makeEncoder(fast: Boolean): MediaCodec {
                val f = MediaFormat(format)
                if (fast) {
                    f.setInteger(MediaFormat.KEY_PRIORITY, 1)
                    f.setInteger(MediaFormat.KEY_OPERATING_RATE, 240)
                }
                val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                try {
                    e.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (t: Throwable) {
                    e.release()
                    throw t
                }
                return e
            }
            val enc = try { makeEncoder(true) } catch (t: Throwable) { makeEncoder(false) }
            encoder = enc
            val surface = enc.createInputSurface()
            enc.start()

            // Аппаратный Canvas рисует текст на GPU и в разы быстрее программного.
            var hw = true
            fun lock(): android.graphics.Canvas {
                if (hw) {
                    try {
                        return surface.lockHardwareCanvas()
                    } catch (t: Throwable) {
                        hw = false
                    }
                }
                return surface.lockCanvas(null)
            }

            val glyphPack = GlyphPacks.get(GlyphPacks.primaryId(style))
            val renderer = AsciiRenderer(clip, style, w, h, glyphPack, GlyphPacks.typeface(ctx, glyphPack.id))
            val info = MediaCodec.BufferInfo()
            var videoTrack = -1
            var audioTrack = -1
            var written = 0

            // Забирает готовые куски из кодера. PTS подменяем своим счётчиком:
            // при записи через Canvas кодер ставит «время стены», а нам нужен ровный fps.
            fun drain(endOfStream: Boolean) {
                while (true) {
                    val idx = enc.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                        }
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            videoTrack = mux.addTrack(enc.outputFormat)
                            if (aFormat != null) audioTrack = mux.addTrack(aFormat)
                            mux.start()
                            muxerStarted = true
                        }
                        idx >= 0 -> {
                            val buf: ByteBuffer = enc.getOutputBuffer(idx)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxerStarted) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                info.presentationTimeUs = written * 1_000_000L / fps
                                mux.writeSampleData(videoTrack, buf, info)
                                written++
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            enc.releaseOutputBuffer(idx, false)
                            if (eos) return
                        }
                    }
                }
            }

            for (i in 0 until clip.frameCount) {
                ensureActive()
                val canvas = lock()
                try {
                    renderer.draw(canvas, i)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                onProgress((i + 1f) / clip.frameCount * 0.95f)
            }
            enc.signalEndOfInputStream()
            drain(true)
            surface.release()

            // Копируем звук, обрезая по длине клипа.
            val ex = extractor
            if (ex != null && audioTrack >= 0 && muxerStarted) {
                ex.selectTrack(audioIndexInSrc)
                val buf = ByteBuffer.allocate(1 shl 20)
                val ai = MediaCodec.BufferInfo()
                while (true) {
                    ensureActive()
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    val t = ex.sampleTime
                    if (t > clip.durationUs) break
                    ai.set(
                        0, size, t,
                        if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                            MediaCodec.BUFFER_FLAG_KEY_FRAME else 0,
                    )
                    mux.writeSampleData(audioTrack, buf, ai)
                    ex.advance()
                }
            }

            mux.stop()
            muxerStarted = false
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            onProgress(1f)
            uri
        } catch (e: Throwable) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            throw e
        } finally {
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
    }
}
