package com.shabbir.tvhome

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal ADB client for this TV's own adbd on 127.0.0.1:5555.
 * The firmware has ro.adb.secure=0, so no key exchange is needed (AUTH is reported as an error).
 * Gives the launcher shell-level commands: start the key injector, trim caches, set home, reboot.
 */
object Adb {
    private const val A_CNXN = 0x4e584e43
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_AUTH = 0x48545541
    private const val VERSION = 0x01000000
    private const val MAXDATA = 256 * 1024

    class AdbException(msg: String) : Exception(msg)

    /** Run one service ("shell:cmd" or "reboot:") and return its output. */
    @Synchronized
    fun run(service: String, timeoutMs: Int = 15000): String {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", 5555), 3000)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream(); val inp = DataInputStream(s.getInputStream())
            send(out, A_CNXN, VERSION, MAXDATA, "host::\u0000".toByteArray())
            var m = read(inp)
            if (m.cmd == A_AUTH) throw AdbException("adb asks for a key on this TV")
            if (m.cmd != A_CNXN) throw AdbException("no CNXN")
            val local = 1
            send(out, A_OPEN, local, 0, (service + "\u0000").toByteArray())
            val buf = ByteArrayOutputStream()
            var remote = 0
            while (true) {
                m = try { read(inp) } catch (e: java.io.EOFException) { break }
                when (m.cmd) {
                    A_OKAY -> remote = m.arg0
                    A_WRTE -> { buf.write(m.data); send(out, A_OKAY, local, m.arg0, ByteArray(0)) }
                    A_CLSE -> { send(out, A_CLSE, local, m.arg0, ByteArray(0)); break }
                }
            }
            if (remote == 0 && buf.size() == 0) { /* service refused or produced nothing */ }
            return buf.toString("UTF-8")
        }
    }

    fun shell(cmd: String, timeoutMs: Int = 15000) = run("shell:$cmd", timeoutMs)

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun send(o: OutputStream, cmd: Int, a0: Int, a1: Int, data: ByteArray) {
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0; for (b in data) sum += (b.toInt() and 0xff)
        h.putInt(cmd).putInt(a0).putInt(a1).putInt(data.size).putInt(sum).putInt(cmd.inv())
        o.write(h.array()); if (data.isNotEmpty()) o.write(data); o.flush()
    }

    private fun read(i: DataInputStream): Msg {
        val h = ByteArray(24); i.readFully(h)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int; val a0 = bb.int; val a1 = bb.int; val len = bb.int
        val d = ByteArray(len); if (len > 0) i.readFully(d)
        return Msg(cmd, a0, a1, d)
    }
}
