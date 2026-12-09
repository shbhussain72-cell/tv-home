package com.shabbir.tvhome

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What every home layout offers the activity. */
abstract class HomeLayout(c: Context) : FrameLayout(c) {
    var apps: List<TvApp> = emptyList()
    var focus = 0
    open val usesSlideshow = true
    open val chipsAlways = false
    abstract fun bind()
    abstract fun focusChanged(animate: Boolean = true)
    open fun tick() {}
    open fun photoChanged(p: Photo?) {}
    open fun weatherChanged() {}
    protected val pal get() = Themes.current()
    protected fun ease() = DecelerateInterpolator(1.6f)

    /** A 16:9 app tile: the app's TV banner when it has one, else icon + name on its colour. */
    protected fun card(app: TvApp, w: Int, h: Int, radius: Float = pal.radius, labelFace: android.graphics.Typeface = Fonts.inter(600)): FrameLayout {
        val f = FrameLayout(context)
        val bg = gradient(intArrayOf(app.color, darken(app.color, 0.35f)), GradientDrawable.Orientation.TL_BR, radius)
        f.background = bg
        f.clipToOutline = true
        if (app.banner != null) {
            f.addView(ImageView(context).apply { setImageBitmap(app.banner); scaleType = ImageView.ScaleType.CENTER_CROP }, LayoutParams(-1, -1))
        } else {
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            app.icon?.let { col.addView(ImageView(context).apply { setImageBitmap(it) }, LinearLayout.LayoutParams(U.px(h * 0.42f).toInt(), U.px(h * 0.42f).toInt())) }
            col.addView(context.text(app.label, h * 0.13f, Color.WHITE, labelFace, Gravity.CENTER).apply { setPadding(U.px(8), U.px(6), U.px(8), 0); maxLines = 1 })
            f.addView(col, LayoutParams(-1, -1))
        }
        return f
    }

    protected fun darken(c: Int, by: Float) = Color.rgb((Color.red(c) * by).toInt(), (Color.green(c) * by).toInt(), (Color.blue(c) * by).toInt())

    protected fun border(focused: Boolean, radius: Float = pal.radius) =
        if (focused) rounded(Color.TRANSPARENT, radius, pal.cardBorder, 3f) else rounded(Color.TRANSPARENT, radius, Color.parseColor("#26FFFFFF"), 1f)

    protected fun overlay(): View = View(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(pal.overlayTop, pal.overlayMid, pal.overlayMid, pal.overlayBottom))
    }

    protected fun phonePill(): TextView = context.text("Phone remote · ${RemoteService.address()} · PIN ${Prefs.pin}", 13f, Color.WHITE, Fonts.inter(500)).apply {
        background = rounded(Color.parseColor("#73000000"), 999f, Color.parseColor("#24FFFFFF"), 1f)
        setPadding(U.px(14), U.px(8), U.px(14), U.px(8))
    }

    fun focusedApp() = apps.getOrNull(focus)
}

// ---------------------------------------------------------------- 1. 3D carousel (default)
class CarouselLayout(c: Context) : HomeLayout(c) {
    override val chipsAlways = true
    private val cards = ArrayList<FrameLayout>()
    private lateinit var clock: TextView; private lateinit var date: TextView; private lateinit var greet: TextView
    private lateinit var title: TextView; private lateinit var credit: TextView
    private val stage = FrameLayout(c).apply { clipChildren = false; clipToPadding = false }

    override fun bind() {
        removeAllViews(); cards.clear(); stage.removeAllViews()
        clipChildren = false
        addView(overlay(), LayoutParams(-1, -1))
        clock = context.text(Clock.time(), if (pal === Themes.neon) 112f else 96f, pal.clockColor, pal.display())
        if (pal === Themes.neon) clock.setShadowLayer(U.px(18f), 0f, 0f, Color.parseColor("#FF4FA8"))
        place(clock, 64, 40)
        date = context.text(Clock.date(), 18f, Color.parseColor("#E0FFFFFF"), Fonts.inter(500)); place(date, 64, if (pal === Themes.neon) 160 else 146)
        greet = context.text(greetingText(), 14f, pal.accent, Fonts.inter(600)).apply { letterSpacing = 0.14f }
        place(greet, 64, if (pal === Themes.neon) 188 else 174)
        placeRight(phonePill(), 56, 48)
        place(stage, 0, 290, 1280, 250)
        for ((i, app) in apps.withIndex()) {
            val card = card(app, 240, 135, labelFace = if (pal === Themes.neon) Fonts.bebas() else Fonts.cormorant(600))
            card.cameraDistance = 9000 * resources.displayMetrics.density
            stage.addView(card, LayoutParams(U.px(240), U.px(135)).apply { leftMargin = U.px(520); topMargin = U.px(50) })
            cards += card
        }
        title = context.text("", if (pal === Themes.neon) 42f else 34f, Color.WHITE, pal.display(), Gravity.CENTER)
        place(title, 0, 532, 1280)
        place(context.text("OK to open · hold OK to move or hide", 13f, Color.parseColor("#B3FFFFFF"), Fonts.inter(400), Gravity.CENTER), 0, 584, 1280)
        credit = context.text("", 11f, Color.parseColor("#99FFFFFF"), Fonts.inter(400), Gravity.END).apply { maxLines = 2 }
        placeRight(credit, 56, 600, 300)
        focusChanged(false)
    }

    private fun greetingText() = if (Prefs.greetingOn) Clock.greeting().uppercase() + (if (Prefs.weatherOn) "  ·  " + Weather.label() else "") else (if (Prefs.weatherOn) Weather.label() else "")

    override fun focusChanged(animate: Boolean) {
        for ((i, v) in cards.withIndex()) {
            val d = i - focus; val ad = abs(d); val f = d == 0
            val x = U.px(d * 232f + if (f) 0f else if (d > 0) 36f else -36f)
            val scale = if (f) 1.22f else maxOf(0.7f, 0.9f - (ad - 1) * 0.08f)
            val rot = if (f) 0f else if (d < 0) 32f else -32f
            val alpha = if (ad > 3) 0f else if (f) 1f else 0.9f - ad * 0.15f
            v.visibility = if (ad > 4) View.INVISIBLE else View.VISIBLE
            v.foreground = border(f)
            v.translationZ = (10 - ad).toFloat() * 2
            v.elevation = if (f) U.px(18f) else U.px(4f)
            if (animate) v.animate().translationX(x).scaleX(scale).scaleY(scale).rotationY(rot).alpha(alpha).setDuration(380).setInterpolator(ease()).start()
            else { v.translationX = x; v.scaleX = scale; v.scaleY = scale; v.rotationY = rot; v.alpha = alpha }
        }
        title.text = focusedApp()?.label ?: "No apps"
    }

    override fun tick() { clock.text = Clock.time(); date.text = Clock.date(); greet.text = greetingText() }
    override fun weatherChanged() { greet.text = greetingText() }
    override fun photoChanged(p: Photo?) { credit.text = if (Prefs.credits && p != null) listOf(p.title, p.credit).filter { it.isNotBlank() }.joinToString("\n") else "" }
}

// ---------------------------------------------------------------- 2. Cinema hero
class CinemaLayout(c: Context) : HomeLayout(c) {
    private lateinit var name: TextView; private lateinit var time: TextView
    private val row = FrameLayout(c).apply { clipChildren = false }
    private val tiles = ArrayList<FrameLayout>()

    override fun bind() {
        removeAllViews(); tiles.clear(); row.removeAllViews(); clipChildren = false
        addView(View(context).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#EB000000"), Color.parseColor("#99000000"), Color.TRANSPARENT)) }, LayoutParams(-1, -1))
        addView(View(context).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.parseColor("#F2000000"), Color.TRANSPARENT, Color.TRANSPARENT)) }, LayoutParams(-1, -1))
        time = context.text("", 15f, Color.parseColor("#D9FFFFFF"), Fonts.inter(600)); placeRight(time, 56, 40)
        place(context.text("NOW SELECTED", 13f, pal.accent, Fonts.inter(700)).apply { letterSpacing = 0.24f }, 72, 150)
        name = context.text("", 84f, Color.WHITE, Fonts.inter(800)).apply { letterSpacing = -0.02f; maxLines = 1 }
        place(name, 72, 176, 900)
        place(context.text("Press OK to open. Left and right pick another app, down shows more options.", 18f, Color.parseColor("#BFFFFFFF"), Fonts.inter(400)).apply { setLineSpacing(0f, 1.4f) }, 72, 286, 560)
        val open = context.text("Open", 16f, Color.BLACK, Fonts.inter(700), Gravity.CENTER).apply { background = rounded(Color.WHITE, 8f); setPadding(U.px(30), U.px(14), U.px(30), U.px(14)) }
        place(open, 72, 368)
        place(context.text("phone: ${RemoteService.address()}  ·  PIN ${Prefs.pin}", 13f, Color.parseColor("#99FFFFFF"), Fonts.inter(500)), 72, 430)
        place(row, 0, 520, 1280, 200)
        for (app in apps) {
            val t = card(app, 220, 124, 10f, Fonts.inter(800)); row.addView(t, LayoutParams(U.px(220), U.px(124)).apply { topMargin = U.px(40) }); tiles += t
        }
        focusChanged(false); tick()
    }

    override fun focusChanged(animate: Boolean) {
        val start = (focus - 1).coerceAtLeast(0)
        var x = 72f
        for ((i, t) in tiles.withIndex()) {
            val f = i == focus
            val tx = U.px(x + (i - start) * 236f - (if (i < start) 2000f else 0f))
            val s = if (f) 1.14f else 1f
            t.foreground = if (f) rounded(Color.TRANSPARENT, 10f, Color.WHITE, 3f) else null
            t.pivotY = U.px(124f); t.pivotX = 0f
            if (animate) t.animate().translationX(tx).scaleX(s).scaleY(s).setDuration(320).setInterpolator(ease()).start()
            else { t.translationX = tx; t.scaleX = s; t.scaleY = s }
            if (f) x += 30f
        }
        name.text = focusedApp()?.label ?: ""
    }

    override fun tick() { time.text = Clock.time() + " " + Clock.ampm() + " · " + Clock.shortDate() }
}

// ---------------------------------------------------------------- 3. Neon city
class NeonLayout(c: Context) : HomeLayout(c) {
    override val usesSlideshow = false
    private lateinit var clock: TextView; private lateinit var ampm: TextView; private lateinit var datePill: TextView
    private val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER or Gravity.BOTTOM; clipChildren = false }
    private val tiles = ArrayList<NeonTile>()
    private var start = 0

    override fun bind() {
        removeAllViews(); tiles.clear(); row.removeAllViews()
        addView(NeonScene(context), LayoutParams(-1, -1))
        clock = object : TextView(context) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                    intArrayOf(Color.WHITE, Color.parseColor("#FFE3F3"), Color.parseColor("#FF6EC7"), Color.parseColor("#7B2FF7"), Color.parseColor("#2DE2FF")),
                    floatArrayOf(0f, 0.4f, 0.52f, 0.53f, 1f), Shader.TileMode.CLAMP)
            }
        }.apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, U.px(136f)); typeface = Fonts.bebas(); includeFontPadding = false
            setShadowLayer(U.px(16f), 0f, 0f, Color.parseColor("#FF2E88")); letterSpacing = 0.02f }
        place(clock, 56, 30)
        ampm = context.text(Clock.ampm(), 32f, Color.parseColor("#FF6EC7"), Fonts.bebas()).apply { setShadowLayer(U.px(10f), 0f, 0f, Color.parseColor("#FF2E88")) }
        place(ampm, 236, 44)
        datePill = context.text("", 14f, Color.parseColor("#BFFCFF"), Fonts.inter(600)).apply {
            letterSpacing = 0.2f; background = rounded(Color.parseColor("#8C0A001E"), 4f, Color.parseColor("#2DE2FF"), 1.5f)
            setPadding(U.px(16), U.px(7), U.px(16), U.px(7)); setShadowLayer(U.px(8f), 0f, 0f, Color.parseColor("#2DE2FF"))
        }
        place(datePill, 56, 166)
        // Owner-supplied logo file (assets/logo.png), shown as-is
        try {
            val logo = context.assets.open("logo.png").use { BitmapFactory.decodeStream(it) }
            placeRight(ImageView(context).apply { setImageBitmap(logo); scaleType = ImageView.ScaleType.FIT_CENTER }, 48, 30, 250, 190)
        } catch (_: Exception) {}
        place(row, 0, 520, 1280, 160)
        for (app in apps) { val t = NeonTile(context, app.label, subFor(app.pkg)); tiles += t }
        place(context.text("LEFT · RIGHT TO CHOOSE    OK TO OPEN    HOLD OK TO MOVE OR HIDE", 11f, Color.parseColor("#B3BFFCFF"), Fonts.inter(600), Gravity.CENTER).apply { letterSpacing = 0.2f }, 0, 690, 1280)
        focusChanged(false); tick()
    }

    private fun subFor(pkg: String) = when {
        pkg.contains("youtube") -> "VIDEO"; pkg.contains("netflix") || pkg.contains("amazon") -> "MOVIES"
        pkg.contains("hotstar") || pkg.contains("sonyliv") -> "LIVE"; pkg.contains("tvcenter") -> "TV"; else -> "APP"
    }

    override fun focusChanged(animate: Boolean) {
        val visible = 6
        if (focus < start) start = focus
        if (focus >= start + visible) start = focus - visible + 1
        row.removeAllViews()
        for (i in start until minOf(tiles.size, start + visible)) {
            val t = tiles[i]; t.focused = i == focus
            row.addView(t, LinearLayout.LayoutParams(U.px(if (t.focused) 222 else 160), U.px(if (t.focused) 130 else 96)).apply {
                leftMargin = U.px(7); rightMargin = U.px(7); bottomMargin = U.px(if (t.focused) 14 else 20) })
        }
    }

    override fun tick() {
        clock.text = Clock.time(); ampm.text = Clock.ampm()
        clock.post { ampm.x = clock.x + clock.width + U.px(8f) } // sit just right of the clock, whatever its width
        datePill.text = Clock.shortDate().uppercase() + (if (Prefs.weatherOn) "   |   " + Weather.label() else "")
    }
    override fun weatherChanged() = tick()
}

/** Slanted neon tile drawn on a canvas (views can't skew). */
@SuppressLint("ViewConstructor")
class NeonTile(c: Context, private val label: String, private val sub: String) : View(c) {
    var focused = false; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val sk = h * 0.18f; val pad = U.px(10f)
        val path = Path().apply { moveTo(sk + pad, pad); lineTo(w - pad, pad); lineTo(w - sk - pad, h - pad); lineTo(pad, h - pad); close() }
        p.style = Paint.Style.FILL
        if (focused) {
            p.shader = LinearGradient(0f, 0f, w, h, Color.parseColor("#FF2E88"), Color.parseColor("#FF8A3D"), Shader.TileMode.CLAMP)
            p.setShadowLayer(U.px(18f), 0f, 0f, Color.parseColor("#FF2E88"))
        } else { p.shader = null; p.color = Color.parseColor("#C708001A"); p.setShadowLayer(0f, 0f, 0f, 0) }
        cv.drawPath(path, p)
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = U.px(2f)
        p.color = if (focused) Color.parseColor("#FFE3F2") else Color.parseColor("#2DE2FF")
        p.setShadowLayer(U.px(8f), 0f, 0f, if (focused) Color.parseColor("#FF2E88") else Color.parseColor("#2DE2FF"))
        cv.drawPath(path, p)
        p.style = Paint.Style.FILL; p.clearShadowLayer(); p.textAlign = Paint.Align.CENTER
        p.typeface = Fonts.bebas(); p.color = Color.WHITE; p.textSize = h * (if (focused) 0.32f else 0.3f)
        cv.drawText(label.uppercase().take(14), w / 2, h * 0.52f, p)
        p.typeface = Fonts.inter(600); p.textSize = h * 0.1f; p.letterSpacing = 0.24f
        p.color = if (focused) Color.WHITE else Color.parseColor("#7EF9FF")
        cv.drawText(sub, w / 2, h * 0.72f, p); p.letterSpacing = 0f
    }
}

/** Synthwave sky, striped sun, skyline photo in duotone, neon grid floor, road, palms and a car. */
class NeonScene(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var skyline: Bitmap? = null
    private var carY = 0f
    // Only the car's small area is redrawn, not the whole scene
    private val bob = object : Runnable { override fun run() {
        carY = if (carY == 0f) -U.px(2f) else 0f
        val k = width / 1280f; invalidate((600 * k).toInt(), (505 * k).toInt(), (680 * k).toInt(), (560 * k).toInt()); postDelayed(this, 900) } }
    init {
        Thread {
            val ph = Photos.list(context).firstOrNull { it.topic == "skyline" } ?: Photos.list(context).firstOrNull()
            skyline = ph?.let { Photos.decode(it, 1280, 720) }
            post { invalidate() }
        }.start()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(bob) }
    override fun onDetachedFromWindow() { removeCallbacks(bob); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val k = w / 1280f
        val horizon = 505 * k
        p.shader = LinearGradient(0f, 0f, 0f, horizon, intArrayOf(Color.parseColor("#0C0020"), Color.parseColor("#3D0A5C"), Color.parseColor("#B5175E"), Color.parseColor("#FF7A3D")),
            floatArrayOf(0f, 0.48f, 0.8f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, horizon, p)
        p.shader = LinearGradient(0f, horizon, 0f, h, Color.parseColor("#1A0026"), Color.parseColor("#0D0016"), Shader.TileMode.CLAMP)
        cv.drawRect(0f, horizon, w, h, p); p.shader = null
        // stars
        p.color = Color.WHITE
        for ((x, y) in listOf(210 to 60, 380 to 120, 760 to 40, 980 to 230, 520 to 200, 1120 to 300, 60 to 260, 900 to 90)) cv.drawCircle(x * k, y * k, 1.3f * k, p)
        // sun with stripes
        val cx = 640 * k; val cy = 340 * k; val r = 200 * k
        p.shader = LinearGradient(0f, cy - r, 0f, cy + r, intArrayOf(Color.parseColor("#FFE36E"), Color.parseColor("#FF8A3D"), Color.parseColor("#FF2E88")), null, Shader.TileMode.CLAMP)
        cv.save(); cv.clipRect(0f, 0f, w, horizon)
        val bands = listOf(0f to 0.56f, 0.59f to 0.67f, 0.71f to 0.78f, 0.83f to 0.88f, 0.94f to 1f)
        for ((a, b) in bands) {
            cv.save(); cv.clipRect(0f, cy - r + 2 * r * a, w, cy - r + 2 * r * b); cv.drawCircle(cx, cy, r, p); cv.restore()
        }
        cv.restore(); p.shader = null
        // birds
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * k; p.color = Color.parseColor("#1A0026")
        for ((bx, by) in listOf(560 to 230, 610 to 205, 700 to 250)) {
            val path = Path().apply { moveTo(bx * k, by * k); quadTo((bx + 8) * k, (by - 7) * k, (bx + 16) * k, by * k); quadTo((bx + 24) * k, (by - 7) * k, (bx + 32) * k, by * k) }
            cv.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
        // skyline photo, greyscale and multiplied into the sky
        skyline?.let { b ->
            val cm = ColorMatrix().apply { setSaturation(0f) }
            val dark = ColorMatrix(floatArrayOf(0.5f, 0f, 0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)); cm.postConcat(dark)
            p.colorFilter = ColorMatrixColorFilter(cm)
            p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
            val srcH = (b.width * 255f / 1280f).toInt().coerceAtMost(b.height)
            val srcTop = ((b.height - srcH) * 0.7f).toInt()
            // draw in horizontal strips so the top edge fades in instead of a hard line
            val strips = 12; val dstTop = 250 * k; val dstH = horizon - dstTop
            for (i in 0 until strips) {
                p.alpha = (255 * minOf(1f, (i + 1) / 6f)).toInt()
                val s0 = srcTop + srcH * i / strips; val s1 = srcTop + srcH * (i + 1) / strips
                cv.drawBitmap(b, android.graphics.Rect(0, s0, b.width, s1), RectF(0f, dstTop + dstH * i / strips, w, dstTop + dstH * (i + 1) / strips), p)
            }
            p.alpha = 255
            p.colorFilter = null; p.xfermode = null
        }
        // grid floor in perspective
        p.color = Color.parseColor("#D9FF40AA"); p.strokeWidth = 2f * k; p.style = Paint.Style.STROKE
        var yy = 0f; var step = 6f
        while (horizon + yy < h) { cv.drawLine(0f, horizon + yy, w, horizon + yy, p); yy += step * k; step *= 1.28f }
        for (i in -14..14) { val bx = cx + i * 90 * k; cv.drawLine(cx + i * 14 * k, horizon, bx + (bx - cx) * 2f, h, p) }
        p.style = Paint.Style.FILL
        // road
        p.color = Color.parseColor("#EB0B0012")
        cv.drawPath(Path().apply { moveTo(622 * k, horizon); lineTo(658 * k, horizon); lineTo(900 * k, h); lineTo(380 * k, h); close() }, p)
        p.color = Color.parseColor("#E6FFD36B")
        for ((a, b) in listOf(515 to 530, 560 to 590, 630 to 690)) cv.drawRect(638 * k, a * k, 642 * k, b * k, p)
        // palms
        p.color = Color.parseColor("#10001C")
        drawPalm(cv, k, 150f, 352f, false); drawPalm(cv, k, 1124f, 352f, true)
        // car with glowing tail lights
        val carX = 640 * k; val cyc = 516 * k + carY
        p.color = Color.parseColor("#0A000F")
        cv.drawPath(Path().apply { moveTo(carX - 22 * k, cyc + 11 * k); lineTo(carX - 15 * k, cyc + 3 * k); lineTo(carX + 15 * k, cyc + 3 * k); lineTo(carX + 22 * k, cyc + 11 * k); close() }, p)
        cv.drawRoundRect(RectF(carX - 32 * k, cyc + 11 * k, carX + 32 * k, cyc + 26 * k), 4 * k, 4 * k, p)
        p.color = Color.parseColor("#FF2E4D"); p.setShadowLayer(10 * k, 0f, 0f, Color.parseColor("#FF2E4D"))
        cv.drawRoundRect(RectF(carX - 28 * k, cyc + 14 * k, carX - 12 * k, cyc + 18 * k), 2 * k, 2 * k, p)
        cv.drawRoundRect(RectF(carX + 12 * k, cyc + 14 * k, carX + 28 * k, cyc + 18 * k), 2 * k, 2 * k, p)
        p.clearShadowLayer()
        // VHS scanlines
        p.color = Color.parseColor("#2E000000")
        var sy = 0f; while (sy < h) { cv.drawRect(0f, sy, w, sy + k, p); sy += 3 * k }
    }

    private fun drawPalm(cv: Canvas, k: Float, tx: Float, ty: Float, mirror: Boolean) {
        cv.save()
        if (mirror) { cv.scale(-1f, 1f, 640 * k, 0f) ; }
        val x = if (mirror) 1280 - tx else tx
        val ox = (x - 150) * k
        cv.translate(ox, 0f)
        val trunk = Path().apply { moveTo(92 * k, 720 * k); cubicTo(104 * k, 600 * k, 118 * k, 470 * k, 150 * k, 352 * k); lineTo(162 * k, 356 * k); cubicTo(134 * k, 470 * k, 122 * k, 600 * k, 112 * k, 720 * k); close() }
        cv.drawPath(trunk, p)
        val fronds = listOf(
            floatArrayOf(110f, 318f, 58f, 324f, 14f, 372f, 64f, 346f, 112f, 344f),
            floatArrayOf(130f, 300f, 86f, 282f, 40f, 292f, 90f, 300f, 124f, 320f),
            floatArrayOf(176f, 300f, 222f, 282f, 266f, 296f, 220f, 300f, 188f, 320f),
            floatArrayOf(206f, 330f, 252f, 344f, 286f, 392f, 246f, 360f, 204f, 352f),
            floatArrayOf(150f, 300f, 166f, 262f, 196f, 246f, 176f, 276f, 168f, 312f))
        for (f in fronds) {
            cv.drawPath(Path().apply { moveTo(156 * k, 352 * k); cubicTo(f[0] * k, f[1] * k, f[2] * k, f[3] * k, f[4] * k, f[5] * k); cubicTo(f[6] * k, f[7] * k, f[8] * k, f[9] * k, 158 * k, 360 * k); close() }, p)
        }
        cv.restore()
    }
}

// ---------------------------------------------------------------- 4. Glass dock + widgets
class DockLayout(c: Context) : HomeLayout(c) {
    private lateinit var clock: TextView; private lateinit var date: TextView; private lateinit var temp: TextView; private lateinit var label: TextView
    private val dock = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; clipChildren = false }
    private val icons = ArrayList<FrameLayout>()
    private var start = 0

    override fun bind() {
        removeAllViews(); icons.clear()
        addView(View(context).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#59000000"), Color.TRANSPARENT, Color.parseColor("#73000000"))) }, LayoutParams(-1, -1))
        val glass = { rounded(Color.parseColor("#2EFFFFFF"), 24f, Color.parseColor("#47FFFFFF"), 1f) }
        val w1 = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = glass(); setPadding(U.px(22), U.px(20), U.px(22), U.px(20)) }
        clock = context.text("", 64f, Color.WHITE, Fonts.inter(300)); date = context.text("", 15f, Color.parseColor("#D9FFFFFF"), Fonts.inter(400))
        w1.addView(clock); w1.addView(date, LinearLayout.LayoutParams(-2, -2).apply { topMargin = U.px(8) })
        place(w1, 56, 48, 250)
        if (Prefs.weatherOn) {
            val w2 = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = glass(); setPadding(U.px(22), U.px(20), U.px(22), U.px(20)) }
            w2.addView(context.text(Prefs.city.uppercase(), 13f, Color.parseColor("#CCFFFFFF"), Fonts.inter(500)).apply { letterSpacing = 0.12f })
            temp = context.text("--°", 40f, Color.WHITE, Fonts.inter(300)); w2.addView(temp, LinearLayout.LayoutParams(-2, -2).apply { topMargin = U.px(8) })
            w2.addView(context.text("Open-Meteo", 13f, Color.parseColor("#BFFFFFFF"), Fonts.inter(400)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = U.px(6) })
            place(w2, 322, 48, 200)
        } else temp = TextView(context)
        val w3 = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = rounded(Color.parseColor("#59000000"), 24f, Color.parseColor("#33FFFFFF"), 1f); setPadding(U.px(20), U.px(18), U.px(20), U.px(18)) }
        w3.addView(context.text("PHONE REMOTE", 12f, Color.parseColor("#BFFFFFFF"), Fonts.inter(500)).apply { letterSpacing = 0.12f })
        w3.addView(context.text(RemoteService.address(), 18f, Color.WHITE, Fonts.inter(600)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = U.px(6) })
        w3.addView(context.text("PIN ${Prefs.pin}", 14f, Color.parseColor("#D9FFFFFF"), Fonts.inter(400)), LinearLayout.LayoutParams(-2, -2).apply { topMargin = U.px(4) })
        placeRight(w3, 56, 48, 280)
        label = context.text("", 22f, Color.WHITE, Fonts.inter(600), Gravity.CENTER).apply { setShadowLayer(U.px(10f), 0f, 2f, Color.BLACK) }
        place(label, 0, 500, 1280)
        val bar = FrameLayout(context).apply { background = rounded(Color.parseColor("#29FFFFFF"), 30f, Color.parseColor("#4DFFFFFF"), 1f); setPadding(U.px(20), U.px(14), U.px(20), U.px(14)); clipChildren = false }
        bar.addView(dock, LayoutParams(-2, -2))
        addView(bar, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = U.px(36) })
        for (app in apps) icons += FrameLayout(context).apply {
            background = gradient(intArrayOf(app.color, darken(app.color, 0.5f)), GradientDrawable.Orientation.TL_BR, 20f); clipToOutline = true
            if (app.icon != null) addView(ImageView(context).apply { setImageBitmap(app.icon); scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(U.px(12), U.px(12), U.px(12), U.px(12)) }, LayoutParams(-1, -1))
        }
        focusChanged(false); tick()
    }

    override fun focusChanged(animate: Boolean) {
        val visible = 9
        if (focus < start) start = focus
        if (focus >= start + visible) start = focus - visible + 1
        dock.removeAllViews()
        for (i in start until minOf(icons.size, start + visible)) {
            val d = abs(i - focus); val s = when (d) { 0 -> 110; 1 -> 84; else -> 72 }
            icons[i].foreground = if (d == 0) rounded(Color.TRANSPARENT, 24f, Color.WHITE, 3f) else null
            dock.addView(icons[i], LinearLayout.LayoutParams(U.px(s), U.px(s)).apply { leftMargin = U.px(7); rightMargin = U.px(7) })
        }
        label.text = focusedApp()?.label ?: ""
    }

    override fun tick() {
        clock.text = Clock.time(); date.text = Clock.date()
        temp.text = Weather.tempC?.let { "$it°" } ?: "--°"
    }
    override fun weatherChanged() = tick()
}

// ---------------------------------------------------------------- 5. Magazine
class MagazineLayout(c: Context) : HomeLayout(c) {
    private lateinit var day: TextView; private lateinit var month: TextView; private lateinit var sub: TextView
    private lateinit var credit: TextView; private lateinit var topic: TextView
    private val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    override fun bind() {
        removeAllViews()
        val panel = FrameLayout(context).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#0E0D0B"), Color.parseColor("#0E0D0B"), Color.parseColor("#F00E0D0B"), Color.TRANSPARENT)) }
        place(panel, 0, 0, 640, 720)
        day = context.text("", 150f, Color.parseColor("#F4EFE6"), Fonts.playfair(700)); place(day, 56, 40)
        month = context.text("", 30f, Color.parseColor("#F4EFE6"), Fonts.playfair(500)); place(month, 250, 96)
        sub = context.text("", 15f, Color.parseColor("#A69F92"), Fonts.inter(400)); place(sub, 252, 140)
        place(View(context).apply { setBackgroundColor(Color.parseColor("#3A362E")) }, 56, 222, 408, 1)
        place(list, 56, 244, 460)
        place(context.text("phone ${RemoteService.address()} · PIN ${Prefs.pin}", 12f, Color.parseColor("#6E685D"), Fonts.inter(400)), 56, 684)
        topic = context.text("", 12f, Color.parseColor("#E8C77A"), Fonts.inter(600), Gravity.END).apply { letterSpacing = 0.2f }
        placeRight(topic, 40, 612, 500)
        credit = context.text("", 22f, Color.parseColor("#F4EFE6"), Fonts.playfair(500), Gravity.END).apply { maxLines = 2 }
        placeRight(credit, 40, 634, 600)
        focusChanged(false); tick()
    }

    override fun focusChanged(animate: Boolean) {
        list.removeAllViews()
        val from = (focus - 2).coerceAtLeast(0)
        for (i in from until minOf(apps.size, from + 7)) {
            val f = i == focus
            val t = context.text(apps[i].label, if (f) 30f else 22f, if (f) Color.parseColor("#E8C77A") else Color.parseColor("#A69F92"), if (f) Fonts.playfair(500) else Fonts.inter(400))
            t.setPadding(U.px(if (f) 18 else 0), U.px(9), 0, U.px(9))
            if (f) t.background = object : android.graphics.drawable.Drawable() {
                val pp = Paint().apply { color = Color.parseColor("#E8C77A") }
                override fun draw(cv: Canvas) { cv.drawRect(0f, bounds.top + U.px(6f), U.px(3f), bounds.bottom - U.px(6f), pp) }
                override fun setAlpha(a: Int) {}; override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
                @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            }
            list.addView(t)
        }
    }

    override fun tick() { day.text = Clock.day(); month.text = Clock.month(); sub.text = Clock.weekdayTime() + (if (Prefs.weatherOn) "  ·  " + Weather.label() else "") }
    override fun photoChanged(p: Photo?) {
        topic.text = if (p != null) "TODAY'S PHOTO · " + (Prefs.TOPIC_NAMES[p.topic] ?: "").uppercase() else ""
        credit.text = if (Prefs.credits && p != null) p.title else ""
    }
    override fun weatherChanged() = tick()
}

// ---------------------------------------------------------------- 6. Orbit: apps as planets on a 360-degree orbit
/** One app drawn as a planet: shaded sphere in the app's colour, optional ring, the app icon on its face. */
@SuppressLint("ViewConstructor")
class PlanetView(c: Context, private val app: TvApp, private val ringed: Boolean) : View(c) {
    var focused = false; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    private fun lighter(col: Int, f: Float) = Color.rgb(
        (Color.red(col) + (255 - Color.red(col)) * f).toInt(), (Color.green(col) + (255 - Color.green(col)) * f).toInt(), (Color.blue(col) + (255 - Color.blue(col)) * f).toInt())
    private fun darker(col: Int, f: Float) = Color.rgb((Color.red(col) * f).toInt(), (Color.green(col) * f).toInt(), (Color.blue(col) * f).toInt())

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h / 2; val r = w * 0.34f
        val base = app.color
        val ringRect = RectF(cx - r * 1.55f, cy - r * 0.42f, cx + r * 1.55f, cy + r * 0.42f)
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = r * 0.16f
            shader = LinearGradient(ringRect.left, 0f, ringRect.right, 0f, intArrayOf(Color.parseColor("#33FFFFFF"), lighter(base, 0.55f), Color.parseColor("#33FFFFFF")), null, Shader.TileMode.CLAMP) }
        // focused: soft halo
        if (focused) {
            p.shader = android.graphics.RadialGradient(cx, cy, r * 1.7f, intArrayOf(Color.parseColor("#998FB8FF"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r * 1.7f, p)
        }
        // ring, back half (behind the sphere)
        if (ringed) { cv.save(); cv.rotate(-18f, cx, cy); cv.drawArc(ringRect, 180f, 180f, false, ringPaint); cv.restore() }
        // sphere with light from the top-left
        p.shader = android.graphics.RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.45f,
            intArrayOf(lighter(base, 0.45f), base, darker(base, 0.35f), darker(base, 0.12f)), floatArrayOf(0f, 0.35f, 0.8f, 1f), Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, r, p)
        // app icon on the planet's face
        app.icon?.let { bmp ->
            cv.save(); clip.reset(); clip.addCircle(cx, cy, r * 0.98f, Path.Direction.CW); cv.clipPath(clip)
            val s = r * 1.05f
            p.shader = null; p.alpha = 235
            cv.drawBitmap(bmp, null, RectF(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2), p); p.alpha = 255
            cv.restore()
        }
        // night side shadow over the icon too, so it reads as a sphere
        p.shader = android.graphics.RadialGradient(cx - r * 0.45f, cy - r * 0.5f, r * 2.1f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.parseColor("#B3000000")),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, r, p)
        // thin atmosphere rim
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.07f
        p.color = if (focused) Color.parseColor("#E68FB8FF") else Color.argb(90, Color.red(lighter(base, 0.6f)), Color.green(lighter(base, 0.6f)), Color.blue(lighter(base, 0.6f)))
        cv.drawCircle(cx, cy, r * 1.02f, p); p.style = Paint.Style.FILL
        // ring, front half
        if (ringed) { cv.save(); cv.rotate(-18f, cx, cy); cv.drawArc(ringRect, 0f, 180f, false, ringPaint); cv.restore() }
    }
}

class OrbitLayout(c: Context) : HomeLayout(c) {
    private lateinit var clock: TextView; private lateinit var date: TextView; private lateinit var name: TextView
    private val planets = ArrayList<PlanetView>()
    private var rot = 0f
    private var anim: android.animation.ValueAnimator? = null
    private val cx = 640f; private val cy = 360f; private val rx = 340f; private val ry = 245f
    private lateinit var orbit: View

    override fun bind() {
        removeAllViews(); planets.clear(); clipChildren = false
        addView(View(context).apply { background = GradientDrawable().apply { gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = U.px(700f); setGradientCenter(0.5f, 0.5f)
            colors = intArrayOf(Color.parseColor("#2602040A"), Color.parseColor("#CC02040A")) } }, LayoutParams(-1, -1))
        // the orbit: dashed trail, dim at the back, bright at the front, plus a faint outer orbit
        orbit = object : View(context) {
            val seg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            override fun onDraw(cv: Canvas) {
                val k = U.k; val n = 180
                for (ring in 0..1) {
                    val ex = if (ring == 0) rx else rx * 1.16f; val ey = if (ring == 0) ry else ry * 1.16f
                    for (i in 0 until n) {
                        if (ring == 1 && i % 3 != 0) continue
                        if (ring == 0 && i % 2 == 1) continue // dashes
                        val a0 = Math.toRadians(i * 360.0 / n); val a1 = Math.toRadians((i + 0.8) * 360.0 / n)
                        val front = ((sin(a0) + 1) / 2).toFloat()          // 0 back .. 1 front
                        seg.strokeWidth = (if (ring == 0) 1.2f + 2.2f * front else 1.2f) * k
                        seg.color = if (ring == 0) Color.argb((50 + 190 * front).toInt(), 143, 184, 255) else Color.argb(45, 200, 215, 255)
                        cv.drawLine((cx + ex * cos(a0).toFloat()) * k, (cy + ey * sin(a0).toFloat()) * k,
                                    (cx + ex * cos(a1).toFloat()) * k, (cy + ey * sin(a1).toFloat()) * k, seg)
                    }
                }
            }
        }
        addView(orbit, LayoutParams(-1, -1))
        clock = context.text("", 96f, Color.parseColor("#EAF2FF"), Fonts.grotesk(300), Gravity.CENTER); place(clock, 0, 268, 1280)
        date = context.text("", 14f, Color.parseColor("#8FB8FF"), Fonts.grotesk(500), Gravity.CENTER).apply { letterSpacing = 0.28f }; place(date, 0, 378, 1280)
        name = context.text("", 18f, Color.WHITE, Fonts.grotesk(500), Gravity.CENTER).apply { letterSpacing = 0.18f }; place(name, 0, 412, 1280)
        place(context.text("phone ${RemoteService.address()} · PIN ${Prefs.pin}", 12f, Color.parseColor("#80EAF2FF"), Fonts.grotesk(400)), 40, 690)
        for ((i, app) in apps.withIndex()) {
            val pv = PlanetView(context, app, ringed = i % 3 == 1)
            addView(pv, LayoutParams(U.px(150), U.px(150))); planets += pv
        }
        rot = targetRot(); layoutPlanets(); tick()
        name.text = (focusedApp()?.label ?: "").uppercase()
    }

    private fun targetRot() = if (apps.isEmpty()) 0f else -focus * 360f / apps.size

    private fun pos(i: Int): Pair<Float, Float> {
        val step = 360f / apps.size.coerceAtLeast(1)
        val a = Math.toRadians((90f + rot + i * step).toDouble())
        return (cx + rx * cos(a).toFloat()) to (cy + ry * sin(a).toFloat())
    }

    private fun layoutPlanets() {
        for ((i, pv) in planets.withIndex()) {
            val (x, y) = pos(i)
            val depth = ((y - (cy - ry)) / (2 * ry)).coerceIn(0f, 1f)
            val s = 0.42f + 0.58f * depth
            pv.translationX = U.px(x - 75f); pv.translationY = U.px(y - 75f)
            pv.scaleX = s; pv.scaleY = s; pv.alpha = 0.5f + 0.5f * depth
            pv.translationZ = depth * 10
            if (pv.focused != (i == focus)) pv.focused = i == focus
        }
    }

    override fun focusChanged(animate: Boolean) {
        name.text = (focusedApp()?.label ?: "").uppercase()
        var target = targetRot()
        while (target - rot > 180f) target -= 360f
        while (target - rot < -180f) target += 360f
        anim?.cancel()
        if (!animate) { rot = target; layoutPlanets(); return }
        anim = android.animation.ValueAnimator.ofFloat(rot, target).apply {
            duration = 450; interpolator = ease()
            addUpdateListener { rot = it.animatedValue as Float; layoutPlanets() }
            start()
        }
    }

    override fun tick() { clock.text = Clock.time(); date.text = Clock.date().uppercase() + (if (Prefs.weatherOn) "   ·   " + Weather.label().uppercase() else "") }
    override fun weatherChanged() = tick()
}

object LayoutFactory {
    fun make(c: Context, id: String): HomeLayout = when (id) {
        "cinema" -> CinemaLayout(c); "neon" -> NeonLayout(c); "dock" -> DockLayout(c)
        "magazine" -> MagazineLayout(c); "orbit" -> OrbitLayout(c); else -> CarouselLayout(c)
    }
    val NAMES = linkedMapOf("carousel" to "3D carousel", "cinema" to "Cinema", "neon" to "Neon city", "dock" to "Glass dock", "magazine" to "Magazine", "orbit" to "Orbit")
}
