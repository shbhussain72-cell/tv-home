package com.shabbir.tvhome

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Phone-to-TV screen mirroring receiver.
 * Stream from the phone app on port 8770:
 *   header line  "TVHMIRROR <session> <width> <height> <audio 0|1>\n"
 *   then packets [type:1][len:4][ptsUs:8][payload]  type 1 = video (H.264), 3 = video config, 2 = audio (PCM16 48k stereo), 4 = new size "w h"
 */
object MirrorServer {
    const val PORT = 8770
    @Volatile var pending: Socket? = null
    @Volatile var pendingHeader: List<String> = emptyList()

    fun start(c: Context, session: () -> String) = thread(name = "mirror-accept", isDaemon = true) {
        while (true) {
            try {
                ServerSocket(PORT).use { ss ->
                    while (true) {
                        val s = ss.accept(); s.tcpNoDelay = true
                        try {
                            val line = readLine(s)
                            val p = line.split(' ')
                            if (p.size < 5 || p[0] != "TVHMIRROR" || p[1] != session()) { s.close(); continue }
                            pending?.let { try { it.close() } catch (_: Exception) {} }
                            pending = s; pendingHeader = p
                            c.startActivity(Intent(c, MirrorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        } catch (e: Exception) { try { s.close() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) { Log.w("TvHome", "mirror server: $e"); Thread.sleep(3000) }
        }
    }

    private fun readLine(s: Socket): String {
        val i = s.getInputStream(); val sb = StringBuilder()
        while (sb.length < 300) { val b = i.read(); if (b < 0 || b == '\n'.code) break; sb.append(b.toChar()) }
        return sb.toString()
    }
}

class MirrorActivity : Activity() {
    private lateinit var surface: SurfaceView
    private lateinit var frame: FrameLayout
    private var sock: Socket? = null
    @Volatile private var running = false
    private var codec: MediaCodec? = null
    private var track: AudioTrack? = null
    private var vw = 0; private var vh = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        frame.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        setContentView(frame)
        val s = MirrorServer.pending; val h = MirrorServer.pendingHeader
        if (s == null || h.size < 5) { finish(); return }
        MirrorServer.pending = null
        sock = s; vw = h[2].toInt(); vh = h[3].toInt()
        val audio = h[4] == "1"
        fit()
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { if (!running) { running = true; thread(name = "mirror-rx") { receive(holder, audio) } } }
            override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) { stop() }
        })
    }

    /** Letterbox / pillarbox the phone picture inside the TV screen. */
    private fun fit() = runOnUiThread {
        val sw = resources.displayMetrics.widthPixels.toFloat(); val sh = resources.displayMetrics.heightPixels.toFloat()
        val scale = minOf(sw / vw, sh / vh)
        surface.layoutParams = FrameLayout.LayoutParams((vw * scale).toInt(), (vh * scale).toInt(), Gravity.CENTER)
    }

    private fun newCodec(holder: SurfaceHolder): MediaCodec {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, vw, vh)
        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply { configure(fmt, holder.surface, null, 0); start() }
    }

    private class Pkt(val type: Int, val pts: Long, val data: ByteArray)
    private val videoQ = java.util.concurrent.LinkedBlockingDeque<Pkt>(240)
    private val audioQ = java.util.concurrent.LinkedBlockingDeque<Pkt>(120)   // up to ~2.4 s, enough to wait for slow video
    @Volatile private var shownPts = -1L        // phone timestamp (us) of the last video frame put on screen
    @Volatile private var shownAtMs = 0L

    /** H.264 key frame (IDR) or parameter set: safe place to restart decoding after dropping a backlog. */
    private fun isKey(d: ByteArray): Boolean {
        var i = 0
        while (i + 4 < d.size && i < 64) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && (d[i + 2].toInt() == 1 || (d[i + 2].toInt() == 0 && d[i + 3].toInt() == 1))) {
                val n = d[if (d[i + 2].toInt() == 1) i + 3 else i + 4].toInt() and 0x1f
                if (n == 5 || n == 7) return true
            }
            i++
        }
        return false
    }

    private fun receive(holder: SurfaceHolder, audio: Boolean) {
        try {
            val inp = DataInputStream(BufferedInputStream(sock!!.getInputStream(), 1 shl 17))
            codec = newCodec(holder)
            if (audio) {
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT))
                    .setTransferMode(AudioTrack.MODE_STREAM).build().also { it.play() }
                thread(name = "mirror-audio") { audioLoop() }
            }
            thread(name = "mirror-in") { decodeInLoop(holder) }
            thread(name = "mirror-out") { decodeOutLoop() }
            // reader: only parses and queues, never waits on the decoder or the speakers
            while (running) {
                val type = inp.readUnsignedByte(); val len = inp.readInt(); val pts = inp.readLong()
                if (len < 0 || len > 8 * 1024 * 1024) break
                val data = ByteArray(len); inp.readFully(data)
                when (type) {
                    2 -> { if (!audioQ.offerLast(Pkt(2, pts, data))) { audioQ.pollFirst(); audioQ.offerLast(Pkt(2, pts, data)) } }
                    else -> if (!videoQ.offerLast(Pkt(type, pts, data))) { videoQ.clear(); videoQ.offerLast(Pkt(type, pts, data)) }
                }
            }
        } catch (e: Exception) {
            Log.i("TvHome", "mirror ended: $e")
        } finally {
            stop()
            runOnUiThread { if (!isFinishing) finish() }
        }
    }

    private fun decodeInLoop(holder: SurfaceHolder) {
        var waitKey = false
        try {
            while (running) {
                val pk = videoQ.pollFirst(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                if (pk.type == 4) {
                    val wh = String(pk.data).split(' '); vw = wh[0].toInt(); vh = wh[1].toInt()
                    val old = codec; codec = null
                    try { old?.stop(); old?.release() } catch (_: Exception) {}
                    fit(); codec = newCodec(holder); continue
                }
                // fallen more than ~6 frames behind: skip ahead to the newest key frame
                if (pk.type == 1 && videoQ.size > 6) { waitKey = true }
                if (waitKey) {
                    if (pk.type == 3 || isKey(pk.data)) waitKey = false else continue
                }
                val c = codec ?: continue
                val ii = c.dequeueInputBuffer(20_000)
                if (ii < 0) continue
                c.getInputBuffer(ii)!!.apply { clear(); put(pk.data) }
                c.queueInputBuffer(ii, 0, pk.data.size, pk.pts, if (pk.type == 3) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
            }
        } catch (e: Exception) { Log.i("TvHome", "mirror in: $e") }
    }

    private fun decodeOutLoop() {
        val info = MediaCodec.BufferInfo()
        while (running) {
            try {
                val c = codec ?: run { Thread.sleep(10); null } ?: continue
                val oi = c.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) { c.releaseOutputBuffer(oi, true); shownPts = info.presentationTimeUs; shownAtMs = System.currentTimeMillis() } // show at once
            } catch (_: IllegalStateException) { Thread.sleep(10) } catch (e: Exception) { if (!running) break }
        }
    }

    /**
     * Plays each sound chunk when the picture has reached the same moment.
     * Audio and video timestamps both come from the phone's monotonic clock.
     * - sound ahead of the picture: wait (the TV's video path is slower)
     * - sound more than 120 ms behind the picture: drop it, so lip-sync can't drift
     * - picture frozen (still screen / no new frames): play sound anyway after a short wait
     */
    private fun audioLoop() {
        // Sound reaches the speaker later than a frame reaches the panel, so release it early by that much.
        // "avsync" (ms, phone Settings) = how much earlier than the picture's timestamp; default 80 ms (user measured 50-100 ms lag).
        val leadUs = 40_000L + Prefs.int("avsync", 80) * 1000L
        try {
            while (running) {
                val pk = audioQ.peekFirst()
                if (pk == null) { Thread.sleep(5); continue }
                val v = shownPts
                val videoStale = System.currentTimeMillis() - shownAtMs > 400
                when {
                    v < 0 && !videoStale -> { Thread.sleep(5); continue }                 // no picture yet
                    !videoStale && pk.pts > v + leadUs -> { Thread.sleep(4); continue }    // wait for the picture
                    !videoStale && pk.pts < v + leadUs - 200_000 -> { audioQ.pollFirst(); continue } // too late: drop
                }
                audioQ.pollFirst()
                val tr = track ?: break
                tr.write(pk.data, 0, pk.data.size, AudioTrack.WRITE_NON_BLOCKING)
            }
        } catch (_: Exception) {}
    }

    private fun stop() {
        running = false
        try { sock?.close() } catch (_: Exception) {}
        try { codec?.stop() } catch (_: Exception) {}; try { codec?.release() } catch (_: Exception) {}; codec = null
        try { track?.stop(); track?.release() } catch (_: Exception) {}; track = null
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME) { stop(); finish(); return true }
        return super.onKeyDown(code, e)
    }

    override fun onStop() { super.onStop(); stop(); finish() }
}
