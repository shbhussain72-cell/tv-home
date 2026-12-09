package com.shabbir.tvhome

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.tv.TvContract
import android.net.Uri
import android.os.StatFs
import android.util.Base64
import android.util.Log
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

/** Talks to the injector (fast keys) and does the TV-level actions the phone and launcher need. */
object TvControl {
    private const val TAG = "TvHome"
    const val HDMI_INPUT = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW6"
    private var sock: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: OutputStreamWriter? = null
    private var din: DataInputStream? = null

    private val io = Any() // guards the injector socket only; never held while sleeping

    private fun connect(): Boolean = synchronized(io) { connectLocked() }

    private fun connectLocked(): Boolean {
        if (sock?.isConnected == true && sock?.isClosed == false) return true
        return try {
            val s = Socket(); s.connect(InetSocketAddress("127.0.0.1", Injector.PORT), 800); s.soTimeout = 8000
            val w = OutputStreamWriter(s.getOutputStream()); w.write(Prefs.token + "\n"); w.write("PING\n"); w.flush()
            val din2 = DataInputStream(s.getInputStream())
            val r = BufferedReader(InputStreamReader(din2))
            if (r.readLine() != "PONG") { s.close(); false } else { sock = s; writer = w; reader = r; din = din2; true }
        } catch (_: Exception) { false }
    }

    private val starting = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Start the injector on a background thread (once at a time); callers don't wait for it. */
    fun warmUp() {
        if (starting.get()) return
        Thread { ensureInjector() }.start()
    }

    private fun cmd(line: String): String? = synchronized(io) {
        repeat(2) {
            if (!connectLocked()) { warmUp(); return null }
            try {
                writer!!.write(line + "\n"); writer!!.flush()
                return reader!!.readLine()
            } catch (_: Exception) { try { sock?.close() } catch (_: Exception) {}; sock = null }
        }
        return null
    }

    /** Start the injector through the TV's own adb if it is not answering. One start at a time; holds no lock while waiting. */
    fun ensureInjector(apk: String? = apkPath) {
        if (connect()) return
        if (!starting.compareAndSet(false, true)) return
        try { startInjector(apk) } finally { starting.set(false) }
    }

    private fun startInjector(apk: String?) {
        val path = apk ?: run { Log.w(TAG, "injector: no apk path"); return }
        // One may already be booting (app_process takes a few seconds on this TV): wait for it first
        val running = try { Adb.shell("pgrep -f 'tvhome[.]Injector'", 4000).isNotBlank() } catch (_: Throwable) { false }
        if (running) { for (i in 0 until 40) { Thread.sleep(250); if (connect()) return } }
        Log.i(TAG, "injector: starting via adb")
        try {
            Adb.shell("pkill -f 'tvhome[.]Injector'", 5000) // separate call: the pattern must not match this shell's own command line
            val out = Adb.shell("CLASSPATH=$path nohup setsid app_process /system/bin com.shabbir.tvhome.Injector ${Prefs.token} </dev/null >/dev/null 2>&1 & sleep 2", 8000)
            Log.i(TAG, "injector: adb said '${out.take(200)}'")
        } catch (e: Throwable) { Log.w(TAG, "injector start failed: $e") }
        for (i in 0 until 60) { Thread.sleep(250); if (connect()) return }
    }

    var apkPath: String? = null

    fun key(code: Int) {
        if (cmd("KEY $code") == null) adbShell("input keyevent $code")
    }
    fun longKey(code: Int) { cmd("LONG $code") }
    fun text(s: String) { cmd("TEXT " + Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)) }
    fun tap(x: Int, y: Int) { if (cmd("TAP $x $y") == null) adbShell("input tap $x $y") }
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int) { if (cmd("SWIPE $x1 $y1 $x2 $y2 $ms") == null) adbShell("input swipe $x1 $y1 $x2 $y2 $ms") }

    fun screenshot(): ByteArray? = synchronized(io) {
        repeat(2) {
            if (!connectLocked()) { warmUp(); return null }
            try {
                writer!!.write("SHOT\n"); writer!!.flush()
                val n = din!!.readInt(); val b = ByteArray(n); din!!.readFully(b); return b
            } catch (_: Exception) { try { sock?.close() } catch (_: Exception) {}; sock = null }
        }
        return null
    }

    /** Shell command with shell-user rights: via injector when running, else via adb. */
    fun shell(c: String): String {
        val r = cmd("SHELL " + Base64.encodeToString(c.toByteArray(), Base64.NO_WRAP))
        return if (r != null && !r.startsWith("ERR")) String(Base64.decode(r, Base64.DEFAULT)) else adbShell(c)
    }

    fun adbShell(c: String): String = try { Adb.shell(c) } catch (e: Exception) { Log.w(TAG, "adb: $e"); "" }

    // ---- TV actions ----
    fun hdmi(c: Context) {
        val i = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(HDMI_INPUT)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (_: Exception) { AppRepo.launch(c, "com.mediatek.wwtv.tvcenter") }
    }

    fun openUrl(c: Context, url: String): Boolean {
        val u = Uri.parse(url.trim())
        val i = Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (u.host?.contains("youtu") == true) i.setPackage("com.google.android.youtube.tv")
        return try { c.startActivity(i); true } catch (_: Exception) {
            try { c.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
        }
    }

    fun volume(c: Context, dir: Int) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (dir) {
            0 -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            else -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
        enforceVolumeLimit(c)
    }

    fun enforceVolumeLimit(c: Context) {
        val lim = Prefs.volLimit; if (lim <= 0) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cap = (max * lim / 100f).toInt()
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) > cap) am.setStreamVolume(AudioManager.STREAM_MUSIC, cap, 0)
    }

    fun sleep() = key(223) // KEYCODE_SLEEP
    fun clearCaches() = shell("pm trim-caches 999999999999")
    fun reboot() { try { Adb.run("reboot:") } catch (_: Exception) { shell("svc power reboot") } }
    fun oldHome(c: Context) {
        shell("cmd package set-home-activity com.kitking.launcher/.MainActivity")
        try { c.startActivity(Intent().setClassName("com.kitking.launcher", "com.kitking.launcher.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
    fun storageFreeMb(): Long = StatFs("/data").availableBytes / (1024 * 1024)

    /** Turn on the pointer's accessibility service (keeps any other services the TV already has on). */
    fun enablePointerService() {
        val me = "com.shabbir.tvhome/com.shabbir.tvhome.PointerService"
        val cur = shell("settings get secure enabled_accessibility_services").trim().let { if (it == "null") "" else it }
        if (cur.contains(me)) return
        val v = if (cur.isBlank()) me else "$cur:$me"
        shell("settings put secure enabled_accessibility_services '$v'; settings put secure accessibility_enabled 1")
    }

    /** One-time grants this launcher needs; done over adb so nothing is asked on screen. */
    fun grantSelf() {
        shell("appops set com.shabbir.tvhome SYSTEM_ALERT_WINDOW allow; appops set com.shabbir.tvhome GET_USAGE_STATS allow; " +
              "cmd package set-home-activity com.shabbir.tvhome/.HomeActivity")
    }

    /** This TV sends itself to standby when the system screen timeout fires, so leave it at "never"
     *  and keep the system dream off. TV Home's own idle screensaver (on the home screen) is used instead. */
    fun applyScreensaver() {
        shell("settings put secure screensaver_enabled 0; settings put system screen_off_timeout 2147483647")
    }
}
