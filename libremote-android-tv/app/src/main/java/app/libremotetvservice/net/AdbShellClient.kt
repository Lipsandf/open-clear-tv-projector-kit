package app.libremotetvservice.net

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight ADB-over-TCP client (port 5555) used on AOSP devices when no native InputConnection is active
 * (e.g. YouTube TV / Cobalt custom on-screen keyboards). Runs strictly on a single worker thread and coalesces
 * rapid typing bursts into minimal `cmd input` invocations.
 */
class AdbShellClient {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "libremote-adb").apply { isDaemon = true }
    }
    private val streamIds = AtomicInteger(1)
    private val lock = Any()

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var connectedHost: String? = null
    private var maxPayload: Int = DEFAULT_MAX_PAYLOAD

    private var targetHost: String? = null
    private var desiredText: String = ""
    private var sentText: String = ""
    private var syncScheduled: Boolean = false
    private var fallbackHandler: ((String) -> Unit)? = null

    fun resetText(text: String) {
        synchronized(lock) {
            desiredText = text
            sentText = text
        }
    }

    fun syncText(host: String, newText: String, onFallback: (String) -> Unit) {
        val shouldSchedule: Boolean
        synchronized(lock) {
            if (targetHost != host) {
                targetHost = host
                sentText = ""
            }
            desiredText = newText
            fallbackHandler = onFallback
            shouldSchedule = !syncScheduled
            if (shouldSchedule) syncScheduled = true
        }
        if (shouldSchedule) {
            executor.execute { drainTextSync() }
        }
    }

    fun pressKey(host: String, keyCode: Int, onFallback: () -> Unit) {
        executor.execute {
            if (!runShell(host, "cmd input keyboard keyevent $keyCode")) {
                onFallback()
            }
        }
    }

    fun disconnect() {
        synchronized(lock) {
            targetHost = null
            desiredText = ""
            sentText = ""
            syncScheduled = false
            fallbackHandler = null
        }
        executor.execute { closeSocket() }
    }

    private fun drainTextSync() {
        while (true) {
            val host: String
            val old: String
            val target: String
            val fallback: ((String) -> Unit)?
            synchronized(lock) {
                val h = targetHost
                if (h == null || sentText == desiredText) {
                    syncScheduled = false
                    return
                }
                host = h
                old = sentText
                target = desiredText
                fallback = fallbackHandler
            }

            val prefix = commonPrefix(old, target)
            val deletedRaw = old.substring(prefix)
            val insertedRaw = target.substring(prefix)
            val deleteCount = toAsciiInput(deletedRaw).length
            val insertedAscii = toAsciiInput(insertedRaw)

            val command = buildInputCommand(deleteCount, insertedAscii)
            val ok = if (command.isEmpty()) true else runShell(host, command)

            if (!ok) {
                synchronized(lock) {
                    sentText = target
                    syncScheduled = false
                }
                fallback?.invoke(target)
                return
            }

            synchronized(lock) {
                sentText = target
            }
        }
    }

    private fun buildInputCommand(deleteCount: Int, inserted: String): String {
        val parts = mutableListOf<String>()
        var remainingDeletes = deleteCount
        while (remainingDeletes > 0) {
            val chunk = minOf(remainingDeletes, 24)
            remainingDeletes -= chunk
            parts += "cmd input keyboard keyevent" + " 67".repeat(chunk)
        }
        if (inserted.isNotEmpty()) {
            val lines = inserted.split('\n')
            lines.forEachIndexed { idx, segment ->
                if (segment.isNotEmpty()) {
                    val escaped = segment.replace("'", "'\\''")
                    parts += "cmd input keyboard text '$escaped'"
                }
                if (idx < lines.lastIndex) {
                    parts += "cmd input keyboard keyevent 66"
                }
            }
        }
        return parts.joinToString("; ")
    }

    private fun runShell(host: String, command: String): Boolean {
        repeat(2) { attempt ->
            if (!ensureConnected(host)) return false
            val localId = streamIds.getAndIncrement()
            val payload = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            val ok = try {
                sendPacket(CMD_OPEN, localId, 0, payload)
                waitForStreamClose(localId)
                true
            } catch (_: IOException) {
                closeSocket()
                false
            }
            if (ok) return true
            if (attempt == 1) return false
        }
        return false
    }

    private fun ensureConnected(host: String): Boolean {
        if (socket != null && connectedHost == host && socket?.isClosed == false) return true
        closeSocket()
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(host, ADB_PORT), CONNECT_TIMEOUT_MS)
            s.soTimeout = READ_TIMEOUT_MS
            s.tcpNoDelay = true
            val inp = DataInputStream(BufferedInputStream(s.getInputStream()))
            val out = s.getOutputStream()
            socket = s
            input = inp
            output = out
            connectedHost = host

            sendPacket(CMD_CNXN, ADB_VERSION, DEFAULT_MAX_PAYLOAD, CNXN_BANNER)
            val reply = readPacket()
            if (reply.cmd != CMD_CNXN) {
                // Requires RSA AUTH (certified TVs or adb.secure=1): decline cleanly so caller falls back.
                closeSocket()
                return false
            }
            maxPayload = reply.arg1.coerceIn(4096, DEFAULT_MAX_PAYLOAD)
            true
        } catch (_: IOException) {
            closeSocket()
            false
        }
    }

    private fun waitForStreamClose(localId: Int) {
        while (true) {
            val pkt = readPacket()
            when (pkt.cmd) {
                CMD_WRTE -> if (pkt.arg1 == localId) sendPacket(CMD_OKAY, localId, pkt.arg0, EMPTY)
                CMD_CLSE -> {
                    if (pkt.arg1 == localId) {
                        sendPacket(CMD_CLSE, localId, pkt.arg0, EMPTY)
                        return
                    }
                }
                CMD_OKAY -> { /* Ready for more data / command running. */ }
            }
        }
    }

    private fun sendPacket(cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val out = output ?: throw IOException("Not connected")
        var sum = 0
        for (b in data) sum += b.toInt() and 0xFF
        val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(data.size)
            .putInt(sum)
            .putInt(cmd.inv())
            .array()
        out.write(hdr)
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun readPacket(): Packet {
        val inp = input ?: throw IOException("Not connected")
        val hdr = ByteArray(24)
        inp.readFully(hdr)
        val buf = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = buf.int
        val arg0 = buf.int
        val arg1 = buf.int
        val len = buf.int
        buf.int // crc
        buf.int // magic
        if (len < 0 || len > 1024 * 1024) throw IOException("Invalid ADB payload size: $len")
        val data = ByteArray(len)
        if (len > 0) inp.readFully(data)
        return Packet(cmd, arg0, arg1, data)
    }

    private fun closeSocket() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
        connectedHost = null
    }

    private class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    companion object {
        private const val ADB_PORT = 5555
        private const val CONNECT_TIMEOUT_MS = 1_500
        private const val READ_TIMEOUT_MS = 4_000
        private const val ADB_VERSION = 0x01000001
        private const val DEFAULT_MAX_PAYLOAD = 262_144

        private const val CMD_CNXN = 0x4E584E43
        private const val CMD_OPEN = 0x4E45504F
        private const val CMD_OKAY = 0x59414B4F
        private const val CMD_CLSE = 0x45534C43
        private const val CMD_WRTE = 0x45545257

        private val EMPTY = ByteArray(0)
        private val CNXN_BANNER = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
        private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")

        private fun commonPrefix(a: String, b: String): Int {
            var i = 0
            val max = minOf(a.length, b.length)
            while (i < max && a[i] == b[i]) i++
            if (i > 0 && Character.isHighSurrogate(a[i - 1])) i--
            return i
        }

        internal fun toAsciiInput(raw: String): String {
            if (raw.isEmpty()) return ""
            val nfd = Normalizer.normalize(raw, Normalizer.Form.NFD)
            val stripped = DIACRITICS.replace(nfd, "")
            val out = StringBuilder(stripped.length)
            for (ch in stripped) {
                if (ch == '\n' || ch in ' '..'~') out.append(ch)
            }
            return out.toString()
        }
    }
}
