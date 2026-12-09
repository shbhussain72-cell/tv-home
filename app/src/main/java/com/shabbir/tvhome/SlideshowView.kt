package com.shabbir.tvhome

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.os.Handler
import android.os.Looper
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.concurrent.Executors

/** Two stacked ImageViews: cross-fade between photos with a slow zoom. Decodes off the main thread. */
class SlideshowView(c: Context) : FrameLayout(c) {
    private val a = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val b = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private var front = a
    private var index = -1
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var running = false
    private var lastBmp: Bitmap? = null
    private var zoomAnim: ObjectAnimator? = null
    var onPhoto: ((Photo?) -> Unit)? = null
    var current: Photo? = null; private set

    init { addView(a, LayoutParams(-1, -1)); addView(b, LayoutParams(-1, -1)) }

    private val tick = object : Runnable {
        override fun run() { next(); main.postDelayed(this, Prefs.speedSec.coerceAtLeast(4) * 1000L) }
    }

    /** Resume where we left off: same photo until its full interval has passed (the interval may be hours). */
    fun start() {
        if (running) return
        running = true
        main.removeCallbacks(tick)
        val photos = Photos.list(context)
        val savedFile = Prefs.str("photoFile", "")
        val shownAt = Prefs.long("photoAt", 0L)
        val i = photos.indexOfFirst { it.file.name == savedFile }
        val due = shownAt + Prefs.speedSec * 1000L
        val now = System.currentTimeMillis()
        if (i >= 0 && now < due) {
            index = i
            load(photos[i], remember = false)
            main.postDelayed(tick, due - now)
        } else main.post(tick)
    }

    fun stop() { running = false; main.removeCallbacks(tick) }

    /** Drop both photos from memory (they are decoded again on return). */
    fun release() {
        stop(); zoomAnim?.cancel()
        a.setImageDrawable(null); b.setImageDrawable(null)
        lastBmp?.let { if (!it.isRecycled) it.recycle() }; lastBmp = null
    }

    /** Interval changed: count it from when the current photo appeared. */
    fun restartTimer() {
        if (!running) return
        main.removeCallbacks(tick)
        val left = Prefs.long("photoAt", 0L) + Prefs.speedSec * 1000L - System.currentTimeMillis()
        main.postDelayed(tick, left.coerceAtLeast(500))
    }

    fun next() {
        val photos = Photos.list(context)
        if (photos.isEmpty()) { onPhoto?.invoke(null); return }
        index = (index + 1) % photos.size
        load(photos[index], remember = true)
    }

    private fun load(p: Photo, remember: Boolean) {
        if (remember) { Prefs.set("photoFile", p.file.name); Prefs.set("photoAt", System.currentTimeMillis()) }
        io.execute {
            val bmp = Photos.decode(p, width.coerceAtLeast(1280), height.coerceAtLeast(720)) ?: return@execute
            main.post { show(bmp, p) }
        }
    }

    private fun show(bmp: Bitmap, p: Photo) {
        val back = if (front === a) b else a
        zoomAnim?.cancel()
        back.setImageBitmap(bmp)
        back.scaleX = 1f; back.scaleY = 1f; back.alpha = 0f
        back.bringToFront()
        ObjectAnimator.ofFloat(back, View.ALPHA, 0f, 1f).apply {
            duration = 1400; interpolator = DecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    val old = lastBmp
                    val prev = front
                    front = back
                    prev.setImageDrawable(null)
                    old?.let { if (!it.isRecycled && it !== bmp) it.recycle() }
                    lastBmp = bmp
                }
            })
        }.start()
        if (Prefs.zoom) {
            zoomAnim = ObjectAnimator.ofPropertyValuesHolder(back,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.08f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.08f)).apply {
                duration = minOf(Prefs.speedSec * 1000L, 20_000L) + 1500; interpolator = LinearInterpolator(); start() // long intervals: zoom once, then hold
            }
        }
        current = p
        onPhoto?.invoke(p)
    }
}
