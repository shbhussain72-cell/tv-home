package com.shabbir.tvhome

import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Runs as the shell user via `app_process` (started over the TV's own adb), like scrcpy's server.
 * Injects keys, text and touches instantly instead of the 1.6 s `input` command.
 * Listens only on 127.0.0.1 and needs the launcher's token on every connection.
 *
 * Protocol, one line per command: TOKEN first line, then
 *   KEY <code> | LONG <code> | TEXT <base64> | TAP <x> <y> | SWIPE <x1> <y1> <x2> <y2> <ms>
 *   SHELL <base64> (reply: base64 output) | SHOT (reply: length + PNG bytes) | PING | QUIT
 */
object Injector {
    const val PORT = 47011

    @JvmStatic
    fun main(args: Array<String>) {
        val token = args.getOrNull(0) ?: return
        val server = ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"))
        val im = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
        val inject = im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        fun send(e: InputEvent) { inject.invoke(im, e, 0) }
        val lastUse = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        thread(isDaemon = true) { while (true) { Thread.sleep(60_000); if (System.currentTimeMillis() - lastUse.get() > 30 * 60_000) System.exit(0) } }

        fun key(code: Int, long: Boolean = false) {
            val now = SystemClock.uptimeMillis()
            send(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
            if (long) {
                Thread.sleep(600)
                send(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS, InputDevice.SOURCE_KEYBOARD))
            }
            send(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
        }
        fun motion(action: Int, x: Float, y: Float, down: Long) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            send(e); e.recycle()
        }
        fun tap(x: Float, y: Float) { val d = SystemClock.uptimeMillis(); motion(MotionEvent.ACTION_DOWN, x, y, d); motion(MotionEvent.ACTION_UP, x, y, d) }
        fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
            val d = SystemClock.uptimeMillis(); motion(MotionEvent.ACTION_DOWN, x1, y1, d)
            val steps = 10
            for (i in 1..steps) { Thread.sleep(ms / steps); motion(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps, d) }
            motion(MotionEvent.ACTION_UP, x2, y2, d)
        }
        fun text(s: String) {
            val km = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            for (ch in s) {
                val evs = km.getEvents(charArrayOf(ch))
                if (evs != null) evs.forEach { send(it) }
                else send(KeyEvent(SystemClock.uptimeMillis(), ch.toString(), KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
            }
        }
        fun shell(cmd: String): ByteArray {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.readBytes(); p.waitFor(); return out
        }

        while (true) {
            val s = server.accept()
            thread {
                s.use { sock ->
                    val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val o = DataOutputStream(sock.getOutputStream())
                    if (r.readLine() != token) return@use
                    while (true) {
                        val line = r.readLine() ?: break
                        lastUse.set(System.currentTimeMillis())
                        val p = line.split(' ')
                        try {
                            when (p[0]) {
                                "PING" -> o.write("PONG\n".toByteArray())
                                "KEY" -> { key(p[1].toInt()); o.write("OK\n".toByteArray()) }
                                "LONG" -> { key(p[1].toInt(), true); o.write("OK\n".toByteArray()) }
                                "TEXT" -> { text(String(Base64.decode(p[1], Base64.DEFAULT))); o.write("OK\n".toByteArray()) }
                                "TAP" -> { tap(p[1].toFloat(), p[2].toFloat()); o.write("OK\n".toByteArray()) }
                                "SWIPE" -> { swipe(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toLong()); o.write("OK\n".toByteArray()) }
                                "SHELL" -> { val b = shell(String(Base64.decode(p[1], Base64.DEFAULT))); o.write((Base64.encodeToString(b, Base64.NO_WRAP) + "\n").toByteArray()) }
                                "SHOT" -> { val b = shell("screencap -p"); o.writeInt(b.size); o.write(b) }
                                "QUIT" -> { o.write("BYE\n".toByteArray()); o.flush(); System.exit(0) }
                                else -> o.write("ERR\n".toByteArray())
                            }
                        } catch (e: Throwable) { o.write("ERR ${e.javaClass.simpleName}\n".toByteArray()) }
                        o.flush()
                    }
                }
            }
        }
    }
}
