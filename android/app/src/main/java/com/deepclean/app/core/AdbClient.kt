package com.deepclean.app.core

import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 极简 ADB 客户端（只实现本机 127.0.0.1 adbd 握手 + 同步 shell）。
 *
 * 用途：在 userdebug / eng 构建或开启了「adb root」的模拟器 / 设备上，adbd 可能以 root 身份监听 TCP，
 * 此时应用可直接连本机端口拿到 uid=0 的 shell —— 这就是「内部临时 Root」能力的通道。
 * 不实现 ADB 私钥签名（AUTH 需要 RSA 密钥配对），遇到 AUTH/TLS 一律按不可用处理并如实上报。
 */
class AdbClient(private val host: String, private val port: Int, private val timeoutMs: Int = 4000) : AutoCloseable {

    enum class Handshake { CONNECTED, AUTH_REQUIRED, UNSUPPORTED, FAILED }

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null

    fun handshake(): Handshake {
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
            s.tcpNoDelay = true
            socket = s
            input = DataInputStream(s.getInputStream().buffered())
            output = s.getOutputStream()
            val banner = "host::\u0000".toByteArray(Charsets.UTF_8)
            val payload = ByteArray(8 + banner.size)
            putLe(payload, 0, ADB_VERSION)
            putLe(payload, 4, MAX_DATA)
            System.arraycopy(banner, 0, payload, 8, banner.size)
            send("CNXN", ADB_VERSION, 0, payload)
            var guard = 0
            while (guard++ < 4) {
                val p = readPacket() ?: return Handshake.FAILED
                when (p.cmd) {
                    A_CNXN -> return Handshake.CONNECTED
                    A_AUTH -> return Handshake.AUTH_REQUIRED
                    A_STLS -> return Handshake.UNSUPPORTED
                    else -> return Handshake.FAILED
                }
            }
            Handshake.FAILED
        } catch (_: Throwable) {
            Handshake.FAILED
        }
    }

    /** 在已握手连接上执行一条 shell 命令并返回输出（手机会以 adbd 的身份执行） */
    fun shell(cmd: String): String {
        val out = output ?: return ""
        val localId = 1
        var remoteId = 0
        val data = ("shell:" + cmd + "\u0000").toByteArray(Charsets.UTF_8)
        send("OPEN", localId, 0, data)
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            val p = readPacket() ?: break
            when (p.cmd) {
                A_OKAY -> {
                    if (remoteId == 0) remoteId = p.arg0
                }
                A_WRTE -> {
                    if (remoteId == 0) remoteId = p.arg0
                    try { send("OKAY", localId, remoteId, ByteArray(0)) } catch (_: Throwable) { }
                    sb.append(String(p.data, Charsets.UTF_8))
                }
                A_CLSE -> break
                else -> {
                }
            }
        }
        return sb.toString().replace("\r\n", "\n").replace("\r", "")
    }

    override fun close() {
        try { socket?.close() } catch (_: Throwable) { }
        socket = null
        input = null
        output = null
    }

    // ------------------------------------------------------------ internals

    private class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun send(cmd: String, arg0: Int, arg1: Int, data: ByteArray) {
        val b = ByteArray(24)
        val c = (cmd[0].code) or (cmd[1].code shl 8) or (cmd[2].code shl 16) or (cmd[3].code shl 24)
        putLe(b, 0, c)
        putLe(b, 4, arg0)
        putLe(b, 8, arg1)
        putLe(b, 12, data.size)
        var sum = 0
        for (x in data) sum += (x.toInt() and 0xFF)
        putLe(b, 16, sum)
        putLe(b, 20, c.inv())
        val o = output ?: throw IllegalStateException("closed")
        o.write(b)
        if (data.isNotEmpty()) o.write(data)
        o.flush()
    }

    private fun readPacket(): Packet? {
        val inp = input ?: return null
        return try {
            val h = ByteArray(24)
            inp.readFully(h)
            val cmd = getLe(h, 0)
            val arg0 = getLe(h, 4)
            val arg1 = getLe(h, 8)
            val len = getLe(h, 12)
            val magic = getLe(h, 20)
            if (magic != cmd.inv() || len < 0 || len > 4 * 1024 * 1024) return null
            val data = ByteArray(len)
            if (len > 0) inp.readFully(data)
            Packet(cmd, arg0, arg1, data)
        } catch (_: Throwable) {
            null
        }
    }

    private fun putLe(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun getLe(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    companion object {
        const val ADB_VERSION = 0x01000001
        const val MAX_DATA = 256 * 1024
        private const val A_CNXN = 0x4e584e43   // "CNXN"
        private const val A_AUTH = 0x48545541   // "AUTH"
        private const val A_STLS = 0x534c5453   // "STLS"
        private const val A_OPEN = 0x4e45504f   // "OPEN"
        private const val A_OKAY = 0x59414b4f   // "OKAY"
        private const val A_CLSE = 0x45534c43   // "CLSE"
        private const val A_WRTE = 0x45545257   // "WRTE"
    }
}
