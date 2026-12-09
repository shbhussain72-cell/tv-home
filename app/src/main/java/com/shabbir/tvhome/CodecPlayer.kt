package com.shabbir.tvhome

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.io.File
import java.io.FileInputStream

/**
 * Plays the video track of one file onto a Surface with MediaExtractor + MediaCodec.
 * Used instead of MediaPlayer because this TV's vendor player rejects WebM (error -5003),
 * while its hardware VP9 / H.264 decoders work fine through MediaCodec. No audio (screensaver).
 */
class CodecPlayer(private val surface: Surface, private val file: File, private val onDone: (ok: Boolean) -> Unit) : Thread("CodecPlayer") {
    @Volatile private var stopped = false
    fun quit() { stopped = true; interrupt() }

    override fun run() {
        var extractor: MediaExtractor? = null; var codec: MediaCodec? = null; var ok = false
        try {
            extractor = MediaExtractor()
            FileInputStream(file).use { extractor.setDataSource(it.fd) }
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            extractor.selectTrack(track)
            val fmt = extractor.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, surface, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var startNs = -1L
            while (!stopped) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(ii, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) {
                    if (startNs < 0) startNs = System.nanoTime() - info.presentationTimeUs * 1000
                    val waitMs = (startNs + info.presentationTimeUs * 1000 - System.nanoTime()) / 1_000_000
                    if (waitMs > 0) sleep(minOf(waitMs, 100))
                    codec.releaseOutputBuffer(oi, waitMs > -40) // drop frames that are already late
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ok = true; break }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.w("TvHome", "video ${file.name}: $e")
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
        }
        if (!stopped) onDone(ok)
    }
}
