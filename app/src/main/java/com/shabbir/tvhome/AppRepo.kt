package com.shabbir.tvhome

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

data class TvApp(
    val pkg: String,
    val label: String,
    val intent: Intent,
    val banner: Bitmap?,   // 16:9 TV banner when the app ships one
    val icon: Bitmap?,
    val color: Int,        // dominant colour for tiles without a banner
)

/** Lists launchable apps, applies the user's order, hidden list and kids mode. */
object AppRepo {
    private const val SELF = "com.shabbir.tvhome"

    /** Never shown: launchers, setup and factory tools, Bluetooth helpers. */
    private val ALWAYS_HIDDEN = setOf(
        SELF, "com.kitking.launcher", "com.spocky.projengmenu", "com.android.tv.settings",
        "com.mediatek.wwtv.setupwizard", "mediatek.factorymenu.ui", "com.android.factorytest",
        "com.airoha.ble.hid", "com.airoha.android.bluetoothlegatt", "com.actions.hidaudio",
        "fusion.android.tv.demo", "com.android.provision", "com.google.android.leanbacklauncher.partnercustomizer",
        "com.android.vending",
    )
    /** Hidden by default but can be shown from the phone. */
    private val DEFAULT_HIDDEN = setOf(
        "com.android.soundrecorder", "com.android.documentsui", "com.mediatek.androidbox", "com.google.android.katniss",
        "com.android.packageinstaller",
    )
    val DEFAULT_ORDER = listOf(
        "com.google.android.youtube.tv", "com.netflix.mediaclient", "com.netflix.ninja", "in.startv.hotstar",
        "com.amazon.amazonvideo.livingroom", "com.sonyliv", "org.videolan.vlc", "com.mediatek.wwtv.tvcenter",
        "com.yablio.sendfilestotv",
    )
    val LABELS = mapOf("com.mediatek.wwtv.tvcenter" to "Live TV", "com.nero.swiftlink.mirror.tv" to "Mirror (1001 TVs)",
        "com.creative.fastscreen.tv" to "FastCast", "com.yablio.sendfilestotv" to "Send Files", "in.startv.hotstar" to "JioHotstar",
        "com.amazon.amazonvideo.livingroom" to "Prime Video", "com.jrm.localmm" to "Media Player", "com.mediatek.wwtv.mediaplayer" to "Media")

    @Volatile private var cache: List<TvApp> = emptyList()

    fun all(c: Context, refresh: Boolean = false): List<TvApp> {
        if (cache.isNotEmpty() && !refresh) return cache
        val pm = c.packageManager
        val found = LinkedHashMap<String, TvApp>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val q = Intent(Intent.ACTION_MAIN).addCategory(cat)
            for (ri in pm.queryIntentActivities(q, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg in ALWAYS_HIDDEN || found.containsKey(pkg)) continue
                val launch = (if (cat == Intent.CATEGORY_LEANBACK_LAUNCHER) pm.getLeanbackLaunchIntentForPackage(pkg) else null)
                    ?: pm.getLaunchIntentForPackage(pkg) ?: continue
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                val banner = try { ri.activityInfo.loadBanner(pm) ?: pm.getApplicationBanner(pkg) } catch (_: Exception) { null }
                val icon = try { ri.loadIcon(pm) } catch (_: Exception) { null }
                val iconBmp = icon?.let { toBitmap(it, 192, 192) }
                found[pkg] = TvApp(
                    pkg, LABELS[pkg] ?: ri.loadLabel(pm).toString(), launch,
                    banner?.let { toBitmap(it, 320, 180) }, iconBmp, iconBmp?.let { dominant(it) } ?: Color.DKGRAY,
                )
            }
        }
        cache = found.values.toList()
        return cache
    }

    fun hiddenSet(): Set<String> {
        val explicitShown = Prefs.list("shown").toSet()
        return Prefs.list("hidden").toSet() + (DEFAULT_HIDDEN - explicitShown)
    }

    /** Apps for the home screen in the user's order. */
    fun visible(c: Context): List<TvApp> {
        val apps = all(c)
        val hidden = hiddenSet()
        var list = apps.filter { it.pkg !in hidden }
        if (Prefs.kids) {
            val allowed = Prefs.kidsApps.toSet()
            list = list.filter { it.pkg in allowed }
        }
        return ordered(list)
    }

    fun ordered(list: List<TvApp>): List<TvApp> {
        val order = Prefs.list("order").ifEmpty { DEFAULT_ORDER }
        val rank = order.withIndex().associate { it.value to it.index }
        return list.sortedWith(compareBy({ rank[it.pkg] ?: (1000) }, { it.label.lowercase() }))
    }

    fun move(c: Context, pkg: String, dir: Int) {
        val cur = ordered(all(c)).map { it.pkg }.toMutableList()
        val i = cur.indexOf(pkg); if (i < 0) return
        val j = (i + dir).coerceIn(0, cur.size - 1)
        cur.removeAt(i); cur.add(j, pkg)
        Prefs.setList("order", cur)
    }

    fun setHidden(pkg: String, hide: Boolean) {
        val hidden = Prefs.list("hidden").toMutableSet()
        val shown = Prefs.list("shown").toMutableSet()
        if (hide) { hidden += pkg; shown -= pkg } else { hidden -= pkg; shown += pkg }
        Prefs.setList("hidden", hidden.toList()); Prefs.setList("shown", shown.toList())
    }

    fun find(c: Context, pkg: String) = all(c).firstOrNull { it.pkg == pkg }

    fun toBitmap(d: Drawable, w: Int, h: Int): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null && d.bitmap.width <= w * 2) return d.bitmap
        val iw = if (d.intrinsicWidth > 0) d.intrinsicWidth else w
        val ih = if (d.intrinsicHeight > 0) d.intrinsicHeight else h
        val s = minOf(w.toFloat() / iw, h.toFloat() / ih, 1.5f)
        val b = Bitmap.createBitmap((iw * s).toInt().coerceAtLeast(1), (ih * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); d.setBounds(0, 0, b.width, b.height); d.draw(cv)
        return b
    }

    private fun dominant(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 16, 16, true)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        for (x in 0 until 16) for (y in 0 until 16) {
            val p = s.getPixel(x, y)
            if (Color.alpha(p) < 200) continue
            val mx = maxOf(Color.red(p), Color.green(p), Color.blue(p)); val mn = minOf(Color.red(p), Color.green(p), Color.blue(p))
            if (mx - mn < 30) continue // skip greys and white
            r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++
        }
        if (n == 0) return Color.rgb(40, 40, 48)
        return Color.rgb((r / n * 0.7).toInt(), (g / n * 0.7).toInt(), (bl / n * 0.7).toInt())
    }

    fun launch(c: Context, pkg: String): Boolean {
        val app = find(c, pkg) ?: return false
        // clear apps sitting in the background first: on this 512 MB TV, Netflix/YouTube need every MB
        Thread { try { TvControl.shell("am kill-all") } catch (_: Exception) {} }.start()
        return try { c.startActivity(Intent(app.intent)); true } catch (e: Exception) { false }
    }

    fun refresh(c: Context) { all(c, true) }

    /** Forget icons and banners (a few MB); they reload the next time the home screen shows. */
    fun dropBitmaps() { cache = emptyList() }

    fun isInstalled(c: Context, pkg: String) = try { c.packageManager.getPackageInfo(pkg, 0); true } catch (_: PackageManager.NameNotFoundException) { false }
}
