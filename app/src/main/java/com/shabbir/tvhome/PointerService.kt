package com.shabbir.tvhome

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Draws the phone-remote pointer as an accessibility overlay. Unlike an app overlay, this does not
 * make Android post "TV Home is displaying over other apps" every time the pointer appears.
 * It listens to no events, so it costs almost nothing while idle.
 */
class PointerService : AccessibilityService() {
    companion object { @Volatile var instance: PointerService? = null }

    private val main = Handler(Looper.getMainLooper())
    private var cursor: View? = null
    private val hide = Runnable { removeCursor() }

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { removeCursor(); instance = null; super.onDestroy() }

    fun show(x: Float, y: Float) = main.post {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = U.px(26)
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; this.x = (x - size / 2).toInt(); this.y = (y - size / 2).toInt() }
        try {
            if (cursor == null) {
                cursor = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#CCFFFFFF")); setStroke(U.px(3), Color.parseColor("#D9B96E")) } }
                wm.addView(cursor, lp)
            } else wm.updateViewLayout(cursor, lp)
        } catch (_: Exception) {}
        main.removeCallbacks(hide); main.postDelayed(hide, 8000)
    }

    fun removeCursor() = main.post {
        cursor?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }
        cursor = null
    }
}
