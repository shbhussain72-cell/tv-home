package com.shabbir.tvhome

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.Executors

/** Phone remote web server (port 8765), the key injector's keeper, and the timers (sleep, bedtime, limits). */
class RemoteService : Service() {
    companion object {
        const val PORT = 8765
        fun address(): String = "${ip() ?: "tv"}:$PORT"
        fun ip(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address }?.hostAddress
        } catch (_: Exception) { null }
    }

    private val pool = Executors.newFixedThreadPool(3)       // background jobs
    private val conns = Executors.newCachedThreadPool()      // one thread per open phone connection
    private var server: ServerSocket? = null
    private val main = Handler(Looper.getMainLooper())
    private var badTries = 0; private var lockedUntil = 0L
    private var cursor: View? = null; private var cx = 640f; private var cy = 360f
    private var bedtimeFiredDay = -1

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t === Looper.getMainLooper().thread) prev?.uncaughtException(t, e) else Log.e("TvHome", "worker ${t.name} died: $e")
        }
        Prefs.init(this); Fonts.init(this); U.init(this)
        TvControl.apkPath = applicationInfo.sourceDir
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("tvhome", "TV Home", NotificationManager.IMPORTANCE_MIN))
            startForeground(1, Notification.Builder(this, "tvhome").setContentTitle("TV Home").setContentText("Phone remote on ${address()}")
                .setSmallIcon(android.R.drawable.ic_media_play).build())
        }
        pool.execute { serve() }
        MirrorServer.start(this) { session() } // phone screen mirroring on port 8770
        // Announce on the network so the phone app finds the TV even when its IP changes
        try {
            val nsd = getSystemService(Context.NSD_SERVICE) as android.net.nsd.NsdManager
            val info = android.net.nsd.NsdServiceInfo().apply { serviceName = "TV Home"; serviceType = "_tvhome._tcp"; port = PORT }
            nsd.registerService(info, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, object : android.net.nsd.NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: android.net.nsd.NsdServiceInfo) {}
                override fun onRegistrationFailed(i: android.net.nsd.NsdServiceInfo, e: Int) { Log.w("TvHome", "nsd failed $e") }
                override fun onServiceUnregistered(i: android.net.nsd.NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: android.net.nsd.NsdServiceInfo, e: Int) {}
            })
        } catch (e: Exception) { Log.w("TvHome", "nsd: $e") }
        pool.execute {
            Log.i("TvHome", "service: setup thread")
            try { TvControl.ensureInjector() } catch (e: Throwable) { Log.w("TvHome", "ensureInjector: $e") }
            if (!Prefs.bool("granted", false)) { TvControl.grantSelf(); TvControl.applyScreensaver(); Prefs.set("granted", true) }
            else TvControl.shell("cmd package set-home-activity com.shabbir.tvhome/.HomeActivity")
            TvControl.enablePointerService()
        }
        main.post(timer)
        Thread({ while (true) { Ps5.probe(); Thread.sleep(20_000) } }, "ps5-probe").apply { isDaemon = true }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() { try { server?.close() } catch (_: Exception) {}; main.removeCallbacks(timer); super.onDestroy() }

    // ------------------------------------------------------------------ timers
    private val timer = object : Runnable {
        override fun run() {
            pool.execute { checks() }
            main.postDelayed(this, 30_000)
        }
    }

    private fun checks() {
        try {
            TvControl.enforceVolumeLimit(this)
            val now = System.currentTimeMillis()
            val sleepAt = Prefs.long("sleepAt", 0)
            if (sleepAt in 1..now) { Prefs.set("sleepAt", 0L); TvControl.sleep() }
            val bt = Prefs.bedtime
            if (bt != "off") {
                val c = Calendar.getInstance(); val hh = bt.substringBefore(':').toInt(); val mm = bt.substringAfter(':').toInt()
                val day = c.get(Calendar.DAY_OF_YEAR)
                if (c.get(Calendar.HOUR_OF_DAY) == hh && c.get(Calendar.MINUTE) in mm..mm + 1 && bedtimeFiredDay != day) { bedtimeFiredDay = day; TvControl.sleep() }
            }
            val lim = Prefs.limitMin
            if (lim > 0 && usedTodayMin() >= lim && foregroundIsApp()) {
                main.post { startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                Prefs.set("_toast", "Today's screen time is used up (${lim / 60} h). It resets at midnight. #" + now)
            }
        } catch (e: Exception) { Log.w("TvHome", "checks: $e") }
    }

    private fun midnight() = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis

    private val notCounted by lazy { setOf(packageName,"com.kitking.launcher", "com.android.systemui", "com.spocky.projengmenu", "android") }

    private fun usedTodayMin(): Int {
        val um = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val ev = um.queryEvents(midnight(), System.currentTimeMillis())
        val e = UsageEvents.Event(); var total = 0L; var fgPkg: String? = null; var fgAt = 0L
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) { fgPkg = e.packageName; fgAt = e.timeStamp }
            else if (e.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND && fgPkg == e.packageName) {
                if (fgPkg !in notCounted) total += e.timeStamp - fgAt; fgPkg = null
            }
        }
        if (fgPkg != null && fgPkg !in notCounted) total += System.currentTimeMillis() - fgAt
        return (total / 60_000).toInt()
    }

    /** Label of the app in front (cached 4 s; usage events are not free on this TV). */
    @Volatile private var frontCache = "" ; @Volatile private var frontAt = 0L
    @Volatile private var frontPkgCache: String? = null; @Volatile private var frontPkgAt = 0L

    private fun frontPkg(): String? {
        if (System.currentTimeMillis() - frontPkgAt < 2000) return frontPkgCache
        frontPkgAt = System.currentTimeMillis()
        frontPkgCache = try {
            val um = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val ev = um.queryEvents(System.currentTimeMillis() - 3 * 3600_000, System.currentTimeMillis())
            val e = UsageEvents.Event(); var last: String? = null
            while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.packageName }
            last
        } catch (_: Exception) { null }
        return frontPkgCache
    }

    /** TV-style apps (they have a TV launcher entry) scroll by moving focus; phone-style apps scroll by touch. */
    private fun isTvStyle(pkg: String?): Boolean = pkg != null && try {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(pkg), 0).isNotEmpty()
    } catch (_: Exception) { false }

    private fun frontAppLabel(): String {
        if (System.currentTimeMillis() - frontAt < 4000) return frontCache
        frontAt = System.currentTimeMillis()
        frontCache = try {
            val last = frontPkg()
            when (last) { null -> ""; packageName -> "Home"; "com.shabbir.tvhome" -> "Home"
                else -> AppRepo.LABELS[last] ?: try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(last, 0)).toString() } catch (_: Exception) { "" } }
        } catch (_: Exception) { "" }
        return frontCache
    }

    private fun foregroundIsApp(): Boolean {
        val um = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val ev = um.queryEvents(System.currentTimeMillis() - 6 * 3600_000, System.currentTimeMillis())
        val e = UsageEvents.Event(); var last: String? = null
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.packageName }
        return last != null && last !in notCounted
    }

    // ------------------------------------------------------------------ pointer (for phone-style apps)
    private fun pointer(dx: Float, dy: Float) = main.post {
        val dm = resources.displayMetrics
        cx = (cx + dx * U.k).coerceIn(0f, dm.widthPixels - 1f); cy = (cy + dy * U.k).coerceIn(0f, dm.heightPixels - 1f)
        PointerService.instance?.let { it.show(cx, cy); return@post }
        pool.execute { TvControl.enablePointerService() }
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val size = U.px(26)
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = (cx - size / 2).toInt(); y = (cy - size / 2).toInt() }
        try {
            if (cursor == null) {
                cursor = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#CCFFFFFF")); setStroke(U.px(3), Color.parseColor("#D9B96E")) } }
                wm.addView(cursor, lp)
            } else wm.updateViewLayout(cursor, lp)
            main.removeCallbacks(hideCursor); main.postDelayed(hideCursor, 8000)
        } catch (e: Exception) { Log.w("TvHome", "pointer: $e") }
    }
    private val hideCursor = Runnable { PointerService.instance?.removeCursor(); cursor?.let { try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }; cursor = null }

    // ------------------------------------------------------------------ HTTP
    private fun session() = sha("${Prefs.pin}:${Prefs.token}")
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private fun serve() {
        while (true) {
            try {
                server = ServerSocket(PORT)
                while (true) { val s = server!!.accept(); conns.execute { handle(s) } }
            } catch (e: Exception) { Log.w("TvHome", "server: $e"); Thread.sleep(3000) }
        }
    }

    private class Req(val method: String, val path: String, val q: Map<String, String>, val headers: Map<String, String>, val body: ByteArray)

    private fun readReq(inp: InputStream): Req? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = inp.read(); if (b < 0) return null
            head.write(b); last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a) break
            if (head.size() > 16384) return null
        }
        val lines = head.toString("UTF-8").split("\r\n")
        val (method, target) = lines[0].split(' ').let { it[0] to it.getOrElse(1) { "/" } }
        val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len > 25 * 1024 * 1024) return null
        val body = ByteArray(len); var got = 0
        while (got < len) { val n = inp.read(body, got, len - got); if (n < 0) break; got += n }
        val path = target.substringBefore('?')
        val q = target.substringAfter('?', "").split('&').filter { '=' in it }
            .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return Req(method, path, q, headers, body)
    }

    private fun respond(o: OutputStream, code: Int, type: String, body: ByteArray, extra: String = "") {
        val status = when (code) { 200 -> "OK"; 401 -> "Unauthorized"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }
        val cache = if (extra.contains("Cache-Control")) "" else "Cache-Control: no-store\r\n"
        o.write(("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n${cache}Connection: keep-alive\r\nKeep-Alive: timeout=30\r\n$extra\r\n").toByteArray())
        o.write(body); o.flush()
    }
    private fun json(o: OutputStream, j: Any, code: Int = 200) = respond(o, code, "application/json", j.toString().toByteArray())

    /** Keep-alive: one phone connection serves many presses, so each press skips the TCP handshake. */
    private fun handle(s: Socket) = try { handleInner(s) } catch (_: Throwable) { try { s.close() } catch (_: Exception) {} }

    private fun handleInner(s: Socket) {
        s.use { sock ->
            sock.soTimeout = 30000; sock.tcpNoDelay = true
            val inp = java.io.BufferedInputStream(sock.getInputStream())
            val o = java.io.BufferedOutputStream(sock.getOutputStream())
            repeat(500) {
                val r = try { readReq(inp) } catch (_: Exception) { null } ?: return
                try { route(r, o) } catch (e: java.net.SocketException) { return } catch (e: Exception) {
                    Log.w("TvHome", "route ${r.path}: $e"); try { json(o, JSONObject().put("error", e.toString()), 500) } catch (_: Exception) { return }
                }
                o.flush()
                if (r.headers["connection"].equals("close", true)) return
            }
        }
    }

    private fun authed(r: Req): Boolean {
        val cookie = r.headers["cookie"].orEmpty().split(';').map { it.trim() }.firstOrNull { it.startsWith("tvh=") }?.substringAfter('=')
        return cookie == session() || r.q["s"] == session()
    }

    private fun route(r: Req, o: OutputStream) {
        when (r.path) {
            "/", "/index.html" -> { respond(o, 200, "text/html; charset=utf-8", assets.open("web/index.html").readBytes()); return }
            "/manifest.json" -> { json(o, JSONObject().put("name", "TV Remote").put("short_name", "TV Remote").put("display", "standalone").put("start_url", "/").put("background_color", "#0B0B0D").put("theme_color", "#0B0B0D")); return }
            "/api/login" -> {
                if (System.currentTimeMillis() < lockedUntil) { json(o, JSONObject().put("ok", false).put("msg", "Too many tries. Wait a minute."), 429); return }
                val pin = JSONObject(String(r.body)).optString("pin")
                if (pin == Prefs.pin) { badTries = 0; respond(o, 200, "application/json", "{\"ok\":true}".toByteArray(), "Set-Cookie: tvh=${session()}; Path=/; Max-Age=31536000; SameSite=Strict\r\n") }
                else { if (++badTries >= 5) { lockedUntil = System.currentTimeMillis() + 60_000; badTries = 0 }; json(o, JSONObject().put("ok", false).put("msg", "Wrong PIN"), 401) }
                return
            }
        }
        if (!authed(r)) { json(o, JSONObject().put("error", "login"), 401); return }
        val q = r.q
        when (r.path) {
            "/api/state" -> json(o, state(q["full"] == "1"))
            "/api/ping" -> json(o, JSONObject().put("ok", true).put("theme", Prefs.theme).put("pointer", Prefs.pointer).put("app", frontAppLabel()).put("v", pageVersion).put("ps5", Ps5.label()))
            "/api/warm" -> { TvControl.warmUp(); ok(o) }
            "/api/icon" -> {
                val app = AppRepo.find(this, q["pkg"].orEmpty())
                val bmp = app?.icon ?: app?.banner
                if (bmp == null) respond(o, 404, "text/plain", ByteArray(0)) else {
                    val bo = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, bo)
                    respond(o, 200, "image/png", bo.toByteArray(), "Cache-Control: max-age=86400\r\n")
                }
            }
            "/api/key" -> { q["code"]?.toIntOrNull()?.let { if (q["long"] == "1") TvControl.longKey(it) else TvControl.key(it) }; ok(o) }
            "/api/text" -> { TvControl.text(String(r.body)); ok(o) }
            "/api/launch" -> { val p = q["pkg"].orEmpty(); main.post { if (!AppRepo.launch(this, p)) Prefs.set("_toast", "Could not open $p #" + System.nanoTime()) }; ok(o) }
            "/api/url" -> { val u = String(r.body); main.post { TvControl.openUrl(this, u) }; ok(o) }
            "/api/setvol" -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                val pct = (q["pct"]?.toIntOrNull() ?: 0).coerceIn(0, 100)
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (max * pct / 100f).toInt(), android.media.AudioManager.FLAG_SHOW_UI)
                TvControl.enforceVolumeLimit(this); ok(o)
            }
            "/api/volume" -> { TvControl.volume(this, q["dir"]?.toIntOrNull() ?: 0); ok(o) }
            "/api/pointer" -> { pointer(q["dx"]?.toFloatOrNull() ?: 0f, q["dy"]?.toFloatOrNull() ?: 0f); ok(o) }
            "/api/tap" -> { main.post(hideCursor); Thread.sleep(80); TvControl.tap(cx.toInt(), cy.toInt()); ok(o) }
            "/api/scroll" -> {
                val raw = q["dy"]?.toFloatOrNull() ?: 0f
                val pkg = frontPkg()
                if (isTvStyle(pkg) && q["touch"] != "1") {
                    // YouTube, Prime, Hotstar...: content scrolls when focus moves
                    val n = (Math.abs(raw) / 180f).toInt().coerceIn(1, 6)
                    repeat(n) { TvControl.key(if (raw > 0) 19 else 20) }
                    json(o, JSONObject().put("ok", true).put("how", "keys")); return
                }
                val dm = resources.displayMetrics
                val dy = raw * U.k
                val x = if (cursor != null || PointerService.instance != null) cx else dm.widthPixels / 2f
                val y0 = (if (dy > 0) dm.heightPixels * 0.3f else dm.heightPixels * 0.7f) // finger moves down = content scrolls up
                val y1 = (y0 + dy).coerceIn(10f, dm.heightPixels - 10f)
                TvControl.swipe(x.toInt(), y0.toInt(), x.toInt(), y1.toInt(), 300)
                json(o, JSONObject().put("ok", true).put("how", "swipe"))
            }
            "/api/screen" -> { val b = TvControl.screenshot(); if (b == null) respond(o, 404, "text/plain", ByteArray(0)) else respond(o, 200, "image/png", b) }
            "/api/upload" -> { val n = Photos.saveUpload(this, r.body); if (n != null) Prefs.set("_next", System.nanoTime().toString()); json(o, JSONObject().put("ok", n != null)) }
            "/api/move" -> { AppRepo.move(this, q["pkg"].orEmpty(), q["dir"]?.toIntOrNull() ?: 0); ok(o) }
            "/api/hide" -> { AppRepo.setHidden(q["pkg"].orEmpty(), q["v"] == "1"); ok(o) }
            "/api/set" -> { setPref(q["k"].orEmpty(), q["v"].orEmpty()); json(o, state(true)) }
            "/api/city" -> { val okCity = Weather.setCity(String(r.body)); json(o, JSONObject().put("ok", okCity).put("city", Prefs.city)) }
            "/api/action" -> { action(q["name"].orEmpty()); json(o, state(true)) }
            else -> respond(o, 404, "text/plain", "not found".toByteArray())
        }
    }

    /** Changes whenever the remote page changes (new TV Home build), so phones reload only then. */
    private val pageVersion by lazy { try { assets.open("web/index.html").use { it.readBytes() }.contentHashCode().toString(16) } catch (_: Exception) { "0" } }

    private fun ok(o: OutputStream) = json(o, JSONObject().put("ok", true))

    private val stringKeys = setOf("layout", "theme", "boot", "sstyle", "bedtime", "movieApp")
    private val intKeys = setOf("speed", "saver", "vlimit", "limit", "avsync", "movieVol")
    private val boolKeys = setOf("clock24", "weather", "greeting", "zoom", "credits", "pointer", "haptic", "mirror", "awake", "kids")
    private val listKeys = setOf("topics", "kidsApps", "locked")

    private fun setPref(k: String, v: String) {
        when (k) {
            in stringKeys -> Prefs.set(k, v)
            in intKeys -> Prefs.set(k, v.toIntOrNull() ?: 0)
            in boolKeys -> Prefs.set(k, v == "1" || v == "true")
            in listKeys -> Prefs.set(k, v)
            "pin" -> if (v.length == 4 && v.all { it.isDigit() }) Prefs.set("pin", v)
            "sleepMin" -> Prefs.set("sleepAt", if ((v.toIntOrNull() ?: 0) > 0) System.currentTimeMillis() + v.toInt() * 60_000L else 0L)
        }
    }

    private fun action(name: String) {
        when (name) {
            "hdmi" -> main.post { TvControl.hdmi(this) }
            "tvsettings" -> main.post { try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { TvControl.key(176) } }
            "home" -> TvControl.key(3)
            "sleep" -> TvControl.sleep()
            "next" -> Prefs.set("_next", System.nanoTime().toString())
            "saver" -> main.post { startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); main.postDelayed({ Prefs.set("_saver", System.nanoTime().toString()) }, 600) }
            "clear" -> TvControl.clearCaches()
            "freemem" -> TvControl.shell("am kill-all")
            "ps5wake" -> pool.execute { ps5Wake() }
            "movie" -> movieMode()
            "restart" -> pool.execute { Thread.sleep(500); TvControl.reboot() }
            "oldhome" -> main.post { TvControl.oldHome(this) }
            "newhome" -> TvControl.grantSelf()
            "injector" -> TvControl.ensureInjector()
            "adblock_on" -> TvControl.shell("settings put global private_dns_mode hostname; settings put global private_dns_specifier dns.adguard-dns.com")
            "adblock_off" -> TvControl.shell("settings put global private_dns_mode opportunistic")
            "store_on" -> TvControl.shell("pm enable com.android.vending")
            "store_off" -> TvControl.shell("am force-stop com.android.vending; pm disable-user --user 0 com.android.vending")
        }
    }

    /** Wake the PS5 over HDMI-CEC (root helper), then switch the TV to its input. */
    private fun ps5Wake() {
        val apk = applicationInfo.sourceDir
        val out = TvControl.shell("su 0 sh -c 'CLASSPATH=$apk app_process /system/bin com.shabbir.tvhome.CecTool wake' 2>&1")
        Log.i("TvHome", "ps5 wake: ${out.take(400)}")
        Thread.sleep(1500)
        main.post { TvControl.hdmi(this) }
    }

    /** One tap before a film: clear memory, stop the phone's live picture, set the movie volume, open the movie app. */
    private fun movieMode() {
        TvControl.shell("am kill-all")
        Prefs.set("mirror", false)
        val vol = Prefs.int("movieVol", 0)
        if (vol > 0) {
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (max * vol / 100f).toInt().coerceAtLeast(1), android.media.AudioManager.FLAG_SHOW_UI)
        }
        val pkg = Prefs.str("movieApp", "com.netflix.mediaclient")
        main.postDelayed({ if (!AppRepo.launch(this, pkg)) Prefs.set("_toast", "Movie app not found #" + System.nanoTime()) }, 600)
    }

    private fun state(full: Boolean = false): JSONObject {
        val sp = Prefs.raw.all
        val settings = JSONObject(); for ((k, v) in sp) if (!k.startsWith("_") && k != "token" && k != "granted" && k != "pin") settings.put(k, v)
        settings.put("layout", Prefs.layout).put("theme", Prefs.theme).put("speed", Prefs.speedSec).put("saver", Prefs.saverMin).put("sstyle", Prefs.saverStyle)
            .put("bedtime", Prefs.bedtime).put("vlimit", Prefs.volLimit).put("limit", Prefs.limitMin).put("boot", Prefs.bootTarget).put("city", Prefs.city)
            .put("clock24", Prefs.clock24).put("weather", Prefs.weatherOn).put("greeting", Prefs.greetingOn).put("zoom", Prefs.zoom).put("credits", Prefs.credits)
            .put("pointer", Prefs.pointer).put("haptic", Prefs.haptic).put("mirror", Prefs.mirror).put("awake", Prefs.awake).put("kids", Prefs.kids)
            .put("topics", Prefs.topics.joinToString(",")).put("avsync", Prefs.int("avsync", 80)).put("movieApp", Prefs.str("movieApp", "com.netflix.mediaclient")).put("movieVol", Prefs.int("movieVol", 0))
        val hidden = AppRepo.hiddenSet()
        val apps = JSONArray()
        for (a in AppRepo.ordered(AppRepo.all(this))) apps.put(JSONObject().put("pkg", a.pkg).put("label", a.label).put("hidden", a.pkg in hidden)
            .put("kids", a.pkg in Prefs.kidsApps).put("locked", a.pkg in Prefs.locked))
        val sleepAt = Prefs.long("sleepAt", 0)
        val storeOn = try { packageManager.getApplicationInfo("com.android.vending", 0).enabled } catch (_: Exception) { false }
        settings.put("store", storeOn)
        settings.put("ps5", Ps5.label()).put("weatherNow", Weather.label())
        settings.put("adblock", android.provider.Settings.Global.getString(contentResolver, "private_dns_specifier") == "dns.adguard-dns.com" &&
            android.provider.Settings.Global.getString(contentResolver, "private_dns_mode") == "hostname")
        return JSONObject().put("settings", settings).put("apps", apps).put("photos", Photos.count(this))
            .put("freeMb", TvControl.storageFreeMb()).put("sleepLeftMin", if (sleepAt > 0) ((sleepAt - System.currentTimeMillis()) / 60000).coerceAtLeast(0) else 0)
            .put("usedMin", if (full) try { usedTodayMin() } catch (_: Exception) { -1 } else -1).put("version", "1.0")
            .put("layouts", JSONObject(LayoutFactory.NAMES as Map<*, *>)).put("themes", JSONObject(Themes.ALL.mapValues { it.value.first } as Map<*, *>)).put("topicNames", JSONObject(Prefs.TOPIC_NAMES as Map<*, *>))
    }
}
