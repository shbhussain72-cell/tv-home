package com.shabbir.tvhome

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Designs are drawn on a 1280x720 grid; U scales that grid to the real screen. */
object U {
    var k = 1f
    fun init(c: Context) { k = c.resources.displayMetrics.widthPixels / 1280f }
    fun px(v: Float) = v * k
    fun px(v: Int) = (v * k).toInt()
}

fun Context.text(s: String = "", size: Float, color: Int = Color.WHITE, face: Typeface = Fonts.inter(), gravity: Int = Gravity.START): TextView =
    TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_PX, U.px(size)); setTextColor(color); typeface = face; this.gravity = gravity
        includeFontPadding = false
        setShadowLayer(U.px(10f), 0f, U.px(1.5f), Color.parseColor("#B3000000")) // readable on bright photos
    }

fun rounded(color: Int, radius: Float, strokeColor: Int = 0, strokeWidth: Float = 0f): GradientDrawable = GradientDrawable().apply {
    setColor(color); cornerRadius = U.px(radius)
    if (strokeWidth > 0) setStroke(U.px(strokeWidth).toInt().coerceAtLeast(1), strokeColor)
}

fun gradient(colors: IntArray, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM, radius: Float = 0f) =
    GradientDrawable(orientation, colors).apply { cornerRadius = U.px(radius) }

/** Absolute placement on the 1280x720 grid. */
fun FrameLayout.place(v: View, x: Int, y: Int, w: Int = FrameLayout.LayoutParams.WRAP_CONTENT, h: Int = FrameLayout.LayoutParams.WRAP_CONTENT): View {
    val lp = FrameLayout.LayoutParams(if (w > 0) U.px(w) else w, if (h > 0) U.px(h) else h)
    lp.leftMargin = U.px(x); lp.topMargin = U.px(y)
    addView(v, lp); return v
}

/** Placement anchored to the right edge. */
fun FrameLayout.placeRight(v: View, right: Int, y: Int, w: Int = FrameLayout.LayoutParams.WRAP_CONTENT, h: Int = FrameLayout.LayoutParams.WRAP_CONTENT): View {
    val lp = FrameLayout.LayoutParams(if (w > 0) U.px(w) else w, if (h > 0) U.px(h) else h, Gravity.END or Gravity.TOP)
    lp.rightMargin = U.px(right); lp.topMargin = U.px(y)
    addView(v, lp); return v
}

object Clock {
    fun time(): String = SimpleDateFormat(if (Prefs.clock24) "HH:mm" else "h:mm", Locale.getDefault()).format(System.currentTimeMillis())
    fun ampm(): String = if (Prefs.clock24) "" else SimpleDateFormat("a", Locale.ENGLISH).format(System.currentTimeMillis())
    fun date(): String = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(System.currentTimeMillis())
    fun shortDate(): String = SimpleDateFormat("EEE · d MMM", Locale.ENGLISH).format(System.currentTimeMillis())
    fun day(): String = SimpleDateFormat("dd", Locale.getDefault()).format(System.currentTimeMillis())
    fun month(): String = SimpleDateFormat("MMMM", Locale.getDefault()).format(System.currentTimeMillis())
    fun weekdayTime(): String = SimpleDateFormat(if (Prefs.clock24) "EEEE · HH:mm" else "EEEE · h:mm a", Locale.getDefault()).format(System.currentTimeMillis())
    fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when { h < 12 -> "Good morning"; h < 17 -> "Good afternoon"; else -> "Good evening" }
    }
}
