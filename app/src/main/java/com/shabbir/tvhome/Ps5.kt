package com.shabbir.tvhome

import android.os.IBinder
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * PS5 on the local network, via its discovery protocol (UDP 9302, no Sony login needed).
 * Answers in rest mode too when "Stay connected to the internet" is on.
 */
object Ps5 {
    data class Status(val ip: String, val name: String, val on: Boolean, val game: String, val at: Long)

    @Volatile var last: Status? = null; private set

    /** Broadcast a search and keep the first PS5 answer (blocking, ~1.5 s). */
    fun probe() {
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 1500
                val msg = "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00030010\n".toByteArray()
                val known = last?.ip
                if (known != null) s.send(DatagramPacket(msg, msg.size, InetAddress.getByName(known), 9302))
                s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), 9302))
                RemoteService.ip()?.let { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName(it.substringBeforeLast('.') + ".255"), 9302)) }
                val buf = ByteArray(2048); val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val txt = String(p.data, 0, p.length)
                val lines = txt.lines()
                val code = lines.firstOrNull()?.split(' ')?.getOrNull(1) ?: ""
                fun field(k: String) = lines.firstOrNull { it.startsWith("$k:") }?.substringAfter(':')?.trim().orEmpty()
                last = Status(p.address.hostAddress ?: "", field("host-name").ifBlank { "PS5" }, code == "200", field("running-app-name"), System.currentTimeMillis())
            }
        } catch (_: java.net.SocketTimeoutException) {
            // no answer: keep the old value for 2 minutes, then forget it (PS5 off or out of the network)
            last?.let { if (System.currentTimeMillis() - it.at > 120_000) last = null }
        } catch (e: Exception) { Log.w("TvHome", "ps5 probe: $e") }
    }

    fun label(): String {
        val s = last ?: return ""
        return if (s.on) (if (s.game.isNotBlank()) "PS5 · Playing ${s.game}" else "PS5 · On") else "PS5 · Rest mode"
    }
}

/**
 * Root-only helper run with app_process: talks to the TV's HDMI-CEC service to wake the PS5
 * (selects it on the HDMI bus, which brings a sleeping console up when HDMI Device Link is on).
 * Usage: CecTool wake   |   CecTool list
 */
object CecTool {
    @JvmStatic
    fun main(args: Array<String>) {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java).invoke(null, "hdmi_control") as IBinder
        val svc = Class.forName("android.hardware.hdmi.IHdmiControlService\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val iface = Class.forName("android.hardware.hdmi.IHdmiControlService")
        val mgrClass = Class.forName("android.hardware.hdmi.HdmiControlManager")
        val mgr = mgrClass.getDeclaredConstructor(iface).apply { isAccessible = true }.newInstance(svc)
        val tv = mgrClass.getMethod("getTvClient").invoke(mgr) ?: run { println("no TV client"); System.exit(1); return }
        @Suppress("UNCHECKED_CAST")
        val devices = try { iface.getMethod("getDeviceList").invoke(svc) as List<Any> } catch (e: Exception) { println("no device list: $e"); emptyList() }
        devices.forEach { println("device $it") }
        if (args.firstOrNull() == "list") { System.exit(0); return }
        val selCb = Class.forName("android.hardware.hdmi.HdmiTvClient\$SelectCallback")
        val cb = java.lang.reflect.Proxy.newProxyInstance(selCb.classLoader, arrayOf(selCb)) { _, m, a -> if (m.name == "onComplete") println("result ${a?.getOrNull(0)}"); null }
        // a PS5 is a playback device (logical address 4, 8 or 11); else the first device on the bus
        val target = devices.firstOrNull { it.toString().contains("PS5", true) } ?: devices.firstOrNull { it.toString().contains("device_type: 4") } ?: devices.firstOrNull()
        if (target != null) {
            val la = target.javaClass.getMethod("getLogicalAddress").invoke(target) as Int
            println("selecting logical address $la")
            try { tv.javaClass.getMethod("deviceSelect", Int::class.javaPrimitiveType, selCb).invoke(tv, la, cb) } catch (e: Exception) { println("deviceSelect: ${e.cause ?: e}") }
        } else {
            println("no CEC device listed: selecting HDMI port 1")
            try { tv.javaClass.getMethod("portSelect", Int::class.javaPrimitiveType, selCb).invoke(tv, 1, cb) } catch (e: Exception) { println("portSelect: ${e.cause ?: e}") }
        }
        // power key to the active source, for consoles that only wake on <User Control Pressed>
        try {
            val send = tv.javaClass.getMethod("sendKeyEvent", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            send.invoke(tv, 224 /* KEYCODE_WAKEUP */, true); Thread.sleep(80); send.invoke(tv, 224, false)
        } catch (e: Exception) { println("sendKeyEvent: ${e.cause ?: e}") }
        Thread.sleep(2000)
        println("done")
        System.exit(0)
    }
}
