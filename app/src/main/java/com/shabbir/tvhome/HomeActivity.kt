package com.shabbir.tvhome

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class HomeActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var show: SlideshowView
    private var layout: HomeLayout? = null
    private lateinit var chips: LinearLayout
    private var overlay: View? = null
    private var overlayKeys: ((Int) -> Boolean)? = null
    private var zone = 0       // 0 = apps, 1 = chips
    private var chip = 0
    private val h = Handler(Looper.getMainLooper())
    private var lastInput = System.currentTimeMillis()
    private var longPressed = false
    private var toastView: TextView? = null
    private var ps5Chip: TextView? = null

    private fun updatePs5Chip() {
        val label = Ps5.label()
        if (label.isBlank()) { ps5Chip?.visibility = View.GONE; return }
        val chip = ps5Chip ?: text("", 13f, Color.WHITE, Fonts.inter(600), Gravity.CENTER).apply {
            setPadding(U.px(14), U.px(7), U.px(14), U.px(7))
            root.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = U.px(14) })
        }.also { ps5Chip = it }
        chip.text = label
        chip.background = rounded(if (Ps5.last?.on == true) Color.parseColor("#CC0B3D91") else Color.parseColor("#99000000"), 999f, Color.parseColor("#4D6FA8FF"), 1f)
        chip.visibility = View.VISIBLE; chip.bringToFront()
    }

    private val chipItems get() = listOf(
        "HDMI 1" to { TvControl.hdmi(this) },
        "All apps" to { showAllApps() },
        "Theme: " + Themes.currentName() to { val ids = Themes.ALL.keys.toList(); Prefs.set("theme", ids[(ids.indexOf(Prefs.theme) + 1) % ids.size]) },
        "Layout: " + (LayoutFactory.NAMES[Prefs.layout] ?: "") to { nextLayout() },
        "Screensaver" to { showAmbient() },
        "Settings" to { openSettings() },
    )

    private val tick = object : Runnable {
        override fun run() {
            layout?.tick()
            updatePs5Chip()
            if (overlay == null && Prefs.saverMin > 0 && System.currentTimeMillis() - lastInput > Prefs.saverMin * 60_000L) showAmbient()
            h.postDelayed(this, 20_000)
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        h.post {
            when (key) {
                "layout", "theme", "hidden", "shown", "order", "kids", "kidsApps", "clock24", "weather", "greeting", "pin", "credits" -> rebuild()
                "topics" -> { Photos.invalidate(); show.next() }
                "speed", "zoom" -> show.restartTimer()
                "city" -> { Weather.refresh(true) }
                "saver", "sstyle" -> Thread { TvControl.applyScreensaver() }.start()
                "_next" -> show.next()
                "_toast" -> toast(Prefs.str("_toast", ""))
                "_saver" -> showAmbient()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this); Fonts.init(this); U.init(this)
        TvControl.apkPath = applicationInfo.sourceDir
        startService(Intent(this, RemoteService::class.java))
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); clipChildren = false }
        show = SlideshowView(this)
        root.addView(show, FrameLayout.LayoutParams(-1, -1))
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        setContentView(root)
        show.onPhoto = { p -> layout?.photoChanged(p) }
        Weather.onUpdate = { h.post { layout?.weatherChanged() } }
        rebuild()
        Prefs.listen(prefListener)
        // reload the app list only when apps are installed, removed or updated
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) { AppRepo.dropBitmaps(); if (hasWindowFocus()) rebuild() }
        }, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        })
    }

    override fun onResume() {
        super.onResume()
        lastInput = System.currentTimeMillis()
        rebuild()
        Weather.refresh()
        h.removeCallbacks(tick); h.post(tick)
    }

    override fun onPause() { super.onPause(); h.removeCallbacks(tick); show.stop() }

    /** Another app is in front: give back every big bitmap and view so YouTube etc. get the RAM (this TV has ~430 MB). */
    override fun onStop() {
        super.onStop()
        closeOverlay()
        layout?.let { root.removeView(it) }; layout = null
        chips.removeAllViews()
        show.release()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) show.release()
        if (level >= TRIM_MEMORY_BACKGROUND) AppRepo.dropBitmaps()
    }

    override fun onDestroy() { Prefs.unlisten(prefListener); super.onDestroy() }

    private fun rebuild() {
        val keepPkg = layout?.focusedApp()?.pkg
        layout?.let { root.removeView(it) }
        root.removeView(chips)
        val want = if (Prefs.layout == "orbit") listOf("space") else null
        if (Photos.topicOverride != want) { Photos.topicOverride = want; Photos.invalidate() }
        val l = LayoutFactory.make(this, Prefs.layout)
        l.apps = AppRepo.visible(this)
        l.focus = l.apps.indexOfFirst { it.pkg == keepPkg }.coerceAtLeast(0)
        l.bind()
        root.addView(l, 1, FrameLayout.LayoutParams(-1, -1))
        layout = l
        show.visibility = if (l.usesSlideshow) View.VISIBLE else View.GONE
        if (l.usesSlideshow) show.start() else show.stop()
        l.photoChanged(show.current)
        buildChips()
        ps5Chip?.let { root.removeView(it) }; ps5Chip = null
        root.addView(chips, 2, FrameLayout.LayoutParams(-1, U.px(48), Gravity.BOTTOM).apply { bottomMargin = U.px(if (Prefs.layout == "carousel") 28 else 96) })
        chips.alpha = if (l.chipsAlways || zone == 1) 1f else 0f
    }

    private fun buildChips() {
        chips.removeAllViews()
        val pal = Themes.current()
        for ((i, item) in chipItems.withIndex()) {
            val f = zone == 1 && i == chip
            val t = text(item.first, 14f, Color.WHITE, Fonts.inter(if (f) 700 else 500), Gravity.CENTER).apply {
                background = rounded(if (f) pal.accent else pal.chipBg, pal.radius, if (f) Color.WHITE else Color.parseColor("#2EFFFFFF"), 1f)
                setTextColor(if (f && pal !== Themes.neon) Color.parseColor("#141414") else Color.WHITE)
                setPadding(U.px(18), 0, U.px(18), 0)
            }
            chips.addView(t, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = U.px(6); rightMargin = U.px(6) })
        }
    }

    private fun setZone(z: Int) {
        zone = z; buildChips()
        val always = layout?.chipsAlways == true
        chips.animate().alpha(if (always || z == 1) 1f else 0f).setDuration(200).start()
    }

    // ------------------------------------------------------------------ keys
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        lastInput = System.currentTimeMillis()
        val code = e.keyCode
        if (overlay != null) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_BACK) { closeOverlay(); return true }
                return overlayKeys?.invoke(code) ?: true
            }
            return true
        }
        val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (ok) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { longPressed = false; e.startTracking(); return true }
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount > 0) {
                if (!longPressed && zone == 0) { longPressed = true; layout?.focusedApp()?.let { appMenu(it) } }
                return true
            }
            if (e.action == KeyEvent.ACTION_UP) { if (!longPressed) activate(); longPressed = false; return true }
        }
        if (e.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e)
        val l = layout ?: return super.dispatchKeyEvent(e)
        when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (zone == 0 && l.focus < l.apps.size - 1) { l.focus++; l.focusChanged() }
                else if (zone == 1 && chip < chipItems.size - 1) { chip++; buildChips() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (zone == 0 && l.focus > 0) { l.focus--; l.focusChanged() }
                else if (zone == 1 && chip > 0) { chip--; buildChips() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (zone == 0) setZone(1); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (zone == 1) setZone(0); return true }
            KeyEvent.KEYCODE_MENU -> { l.focusedApp()?.let { appMenu(it) }; return true }
            KeyEvent.KEYCODE_BACK -> { if (zone == 1) setZone(0); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun activate() {
        if (zone == 1) { chipItems.getOrNull(chip)?.second?.invoke(); return }
        val app = layout?.focusedApp() ?: return
        launchApp(app.pkg)
    }

    fun launchApp(pkg: String) {
        if (pkg in Prefs.locked) { askPin { AppRepo.launch(this, pkg) }; return }
        if (!AppRepo.launch(this, pkg)) toast("Could not open that app")
    }

    private fun nextLayout() {
        val ids = LayoutFactory.NAMES.keys.toList()
        Prefs.set("layout", ids[(ids.indexOf(Prefs.layout) + 1) % ids.size])
    }

    private fun openSettings() {
        try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ overlays
    private fun showOverlay(v: View, keys: (Int) -> Boolean) {
        closeOverlay(); overlay = v; overlayKeys = keys
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        v.alpha = 0f; v.animate().alpha(1f).setDuration(200).start()
    }

    private fun closeOverlay() { overlay?.let { root.removeView(it) }; overlay = null; overlayKeys = null; lastInput = System.currentTimeMillis() }

    private fun showAmbient() {
        if (overlay is AmbientView) return
        show.stop()
        showOverlay(AmbientView(this)) { closeOverlay(); if (layout?.usesSlideshow == true) show.start(); true }
    }

    private fun menuPanel(title: String, items: List<String>, onPick: (Int) -> Unit) {
        val pal = Themes.current()
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#B3000000")) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(Color.parseColor("#F2141318"), 18f, pal.accent, 1f); setPadding(U.px(24), U.px(20), U.px(24), U.px(20)) }
        box.addView(text(title, 22f, Color.WHITE, pal.display()), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = U.px(12) })
        val rows = items.map { s -> text(s, 17f, Color.WHITE, Fonts.inter(500)).apply { setPadding(U.px(16), U.px(12), U.px(16), U.px(12)) } }
        rows.forEach { box.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        dim.addView(box, FrameLayout.LayoutParams(U.px(420), -2, Gravity.CENTER))
        var sel = 0
        fun paint() = rows.forEachIndexed { i, t -> t.background = if (i == sel) rounded(pal.accent, 10f) else null; t.setTextColor(if (i == sel && pal !== Themes.neon) Color.parseColor("#141414") else Color.WHITE) }
        paint()
        showOverlay(dim) { code ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { sel = (sel + 1) % rows.size; paint() }
                KeyEvent.KEYCODE_DPAD_UP -> { sel = (sel - 1 + rows.size) % rows.size; paint() }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { closeOverlay(); onPick(sel) }
            }
            true
        }
    }

    private fun appMenu(app: TvApp) {
        menuPanel(app.label, listOf("Open", "Move left", "Move right", "Hide from home", "Cancel")) { i ->
            when (i) {
                0 -> launchApp(app.pkg)
                1 -> AppRepo.move(this, app.pkg, -1)
                2 -> AppRepo.move(this, app.pkg, 1)
                3 -> { AppRepo.setHidden(app.pkg, true); toast("${app.label} hidden. Show it again from All apps or the phone.") }
            }
        }
    }

    private fun showAllApps() {
        val pal = Themes.current()
        val all = AppRepo.ordered(AppRepo.all(this))
        val hidden = AppRepo.hiddenSet()
        val panel = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F00A0A0C")) }
        panel.place(text("All apps", 34f, Color.WHITE, pal.display()), 64, 40)
        panel.place(text("OK open · MENU or hold OK to show or hide on home · BACK close", 14f, Color.parseColor("#99FFFFFF"), Fonts.inter(400)), 64, 92)
        val cols = 5; val cw = 210; val ch = 118; val gap = 20
        val cards = all.mapIndexed { i, app ->
            val card = FrameLayout(this).apply {
                background = gradient(intArrayOf(app.color, Color.rgb(Color.red(app.color) / 3, Color.green(app.color) / 3, Color.blue(app.color) / 3)), android.graphics.drawable.GradientDrawable.Orientation.TL_BR, 12f)
                clipToOutline = true
                if (app.banner != null) addView(android.widget.ImageView(context).apply { setImageBitmap(app.banner); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(-1, -1))
                else addView(text(app.label, 17f, Color.WHITE, Fonts.inter(600), Gravity.CENTER), FrameLayout.LayoutParams(-1, -1))
                alpha = if (app.pkg in hidden) 0.35f else 1f
            }
            panel.place(card, 64 + (i % cols) * (cw + gap), 140 + (i / cols) * (ch + gap + 26), cw, ch)
            panel.place(text(app.label + if (app.pkg in hidden) "  (hidden)" else "", 13f, Color.parseColor("#CCFFFFFF"), Fonts.inter(500)).apply { maxLines = 1 }, 64 + (i % cols) * (cw + gap), 140 + (i / cols) * (ch + gap + 26) + ch + 6, cw)
            card
        }
        var sel = 0
        fun paint() {
            cards.forEachIndexed { i, c -> c.foreground = if (i == sel) rounded(Color.TRANSPARENT, 12f, pal.accent, 3f) else null }
            val rowsVisible = 4; val row = sel / cols
            panel.scrollTo(0, U.px(maxOf(0, row - rowsVisible + 2) * (ch + gap + 26)))
        }
        paint()
        showOverlay(panel) { code ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> sel = minOf(cards.size - 1, sel + 1)
                KeyEvent.KEYCODE_DPAD_LEFT -> sel = maxOf(0, sel - 1)
                KeyEvent.KEYCODE_DPAD_DOWN -> sel = minOf(cards.size - 1, sel + cols)
                KeyEvent.KEYCODE_DPAD_UP -> sel = maxOf(0, sel - cols)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { val p = all[sel].pkg; closeOverlay(); launchApp(p); return@showOverlay true }
                KeyEvent.KEYCODE_MENU -> { val a = all[sel]; val hid = a.pkg in AppRepo.hiddenSet(); AppRepo.setHidden(a.pkg, !hid); closeOverlay(); showAllApps(); return@showOverlay true }
            }
            paint(); true
        }
    }

    private fun askPin(onOk: () -> Unit) {
        val pal = Themes.current()
        val digits = intArrayOf(0, 0, 0, 0); var pos = 0
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#D9000000")) }
        val label = text("Enter PIN", 26f, Color.WHITE, pal.display(), Gravity.CENTER)
        val row = text("", 64f, Color.WHITE, Fonts.inter(300), Gravity.CENTER).apply { letterSpacing = 0.4f }
        dim.place(label, 0, 230, 1280); dim.place(row, 0, 300, 1280)
        dim.place(text("Up · down to change a digit, left · right to move, OK to enter", 14f, Color.parseColor("#99FFFFFF"), Fonts.inter(400), Gravity.CENTER), 0, 420, 1280)
        fun paint() { row.text = digits.mapIndexed { i, d -> if (i == pos) "[$d]" else "$d" }.joinToString(" ") }
        paint()
        showOverlay(dim) { code ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> digits[pos] = (digits[pos] + 1) % 10
                KeyEvent.KEYCODE_DPAD_DOWN -> digits[pos] = (digits[pos] + 9) % 10
                KeyEvent.KEYCODE_DPAD_LEFT -> pos = maxOf(0, pos - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> pos = minOf(3, pos + 1)
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { digits[pos] = code - KeyEvent.KEYCODE_0; pos = minOf(3, pos + 1) }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    closeOverlay()
                    if (digits.joinToString("") == Prefs.pin) onOk() else toast("Wrong PIN")
                    return@showOverlay true
                }
            }
            paint(); true
        }
    }

    fun toast(msg: String) {
        if (msg.isBlank()) return
        toastView?.let { root.removeView(it) }
        val t = text(msg, 16f, Color.WHITE, Fonts.inter(500), Gravity.CENTER).apply {
            background = rounded(Color.parseColor("#E6141318"), 12f, Themes.current().accent, 1f); setPadding(U.px(20), U.px(12), U.px(20), U.px(12))
        }
        root.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = U.px(36) })
        toastView = t
        h.postDelayed({ root.removeView(t); if (toastView === t) toastView = null }, 3000)
    }
}
