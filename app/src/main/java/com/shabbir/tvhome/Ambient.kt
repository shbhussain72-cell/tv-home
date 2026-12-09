package com.shabbir.tvhome

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.view.SurfaceHolder
import android.view.SurfaceView
import org.json.JSONObject
import java.io.File

/** Screensaver: photo + clock (+ weather), clock + weather, or clock only. Used in-app and as the system dream. */
class AmbientView(c: Context) : FrameLayout(c) {
    private val show = SlideshowView(c)
    private val clock: TextView
    private val line: TextView
    private val credit: TextView
    private val h = Handler(Looper.getMainLooper())
    private val video = SurfaceView(c)
    private var player: CodecPlayer? = null
    private var failCount = 0
    private var surfaceReady = false
    private var videos: List<File> = emptyList()
    private var vIndex = -1
    private val vCredits by lazy { try { JSONObject(File(videoDir(c), "credits.json").readText()) } catch (_: Exception) { JSONObject() } }

    companion object {
        fun videoDir(c: Context) = File(c.getExternalFilesDir(null), "videos")
        fun videoFiles(c: Context) = (videoDir(c).listFiles { f -> f.name.endsWith(".mp4") || f.name.endsWith(".webm") } ?: emptyArray()).sortedBy { it.name }.shuffled()
    }

    private fun nextVideo() {
        if (videos.isEmpty()) return
        vIndex = (vIndex + 1) % videos.size
        val f = videos[vIndex]
        val m = vCredits.optJSONObject(f.name)
        credit.text = if (Prefs.credits && m != null) m.optString("title") + "\n" + m.optString("credit") + "\nPress any button to wake" else "Press any button to wake"
        if (!surfaceReady) return
        player?.quit()
        val fails = failCount
        player = CodecPlayer(video.holder.surface, f) { ok ->
            h.post { if (ok) failCount = 0 else failCount++; if (failCount < videos.size) nextVideo() else showPhotosInstead() }
        }.also { it.start() }
        if (fails >= videos.size) showPhotosInstead()
    }
    /** If no video can be played, fall back to the photo slideshow. */
    private fun showPhotosInstead() {
        if (show.parent != null) return
        removeView(video); addView(show, 0, LayoutParams(-1, -1)); show.start()
    }
    private val tick = object : Runnable { override fun run() { update(); h.postDelayed(this, 15_000) } }

    init {
        setBackgroundColor(Color.BLACK)
        val style = Prefs.saverStyle
        videos = if (style == "video") videoFiles(c) else emptyList()
        if (videos.isNotEmpty()) addView(video, LayoutParams(-1, -1, Gravity.CENTER))
        else if (style != "clock") addView(show, LayoutParams(-1, -1))
        if (style == "weather") show.alpha = 0.45f
        addView(View(c).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.parseColor("#B3000000"), Color.TRANSPARENT, Color.TRANSPARENT)) }, LayoutParams(-1, -1))
        val big = style == "clock" || style == "weather"
        clock = c.text("", if (big) 200f else 120f, Color.WHITE, Fonts.inter(200), if (big) Gravity.CENTER else Gravity.START).apply { letterSpacing = -0.03f }
        line = c.text("", if (big) 26f else 20f, Color.parseColor("#E6FFFFFF"), Fonts.inter(400), if (big) Gravity.CENTER else Gravity.START)
        credit = c.text("", 13f, Color.parseColor("#B3FFFFFF"), Fonts.inter(400), Gravity.END).apply { maxLines = 3 }
        if (big) { place(clock, 0, 200, 1280); place(line, 0, 440, 1280) }
        else { place(clock, 64, 470); place(line, 66, 610) }
        placeRight(credit, 56, 640, 360)
        show.onPhoto = { p -> credit.text = if (Prefs.credits && p != null) listOf(p.title, p.credit).filter { it.isNotBlank() }.joinToString("\n") + "\nPress any button to wake" else "Press any button to wake" }
        Weather.onUpdate = { h.post { update() } }
        video.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { surfaceReady = true; vIndex--; nextVideo() }
            override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) { surfaceReady = false; player?.quit(); player = null }
        })
    }

    private fun update() {
        clock.text = Clock.time()
        line.text = Clock.date() + (if (Prefs.weatherOn) "   |   " + Weather.label() else "")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); Weather.refresh(); h.post(tick)
        if (videos.isNotEmpty()) nextVideo() else if (Prefs.saverStyle != "clock") show.start()
    }
    override fun onDetachedFromWindow() { h.removeCallbacks(tick); show.stop(); player?.quit(); player = null; super.onDetachedFromWindow() }
}

/** System screensaver entry, so the slideshow also runs over other apps when the TV is idle. */
class SlideshowDream : DreamService() {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Prefs.init(this); Fonts.init(this); U.init(this)
        isInteractive = false; isFullscreen = true
        setContentView(AmbientView(this))
    }
}
