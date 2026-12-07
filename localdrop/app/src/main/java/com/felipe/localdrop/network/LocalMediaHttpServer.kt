package com.felipe.localdrop.network

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight zero-copy HTTP server with byte-range (`HTTP 206`) support for streaming local phone files
 * (videos, audio, images) directly to a TV/projector without copying gigabytes first.
 */
object LocalMediaHttpServer {

    data class HostedMedia(
        val token: String,
        val uriString: String?,
        val filePath: String?,
        val mimeType: String,
        val fileSize: Long
    )

    private val entries = ConcurrentHashMap<String, HostedMedia>()
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null

    @Volatile
    private var running = false

    @Synchronized
    fun hostContentUri(context: Context, uri: Uri, mimeType: String, sizeBytes: Long, myIp: String): String {
        ensureStarted(context.applicationContext)
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        entries[token] = HostedMedia(token, uri.toString(), null, mimeType, sizeBytes)
        return "http://$myIp:${Protocol.STREAM_HTTP_PORT}/media/$token"
    }

    @Synchronized
    fun hostLocalFile(context: Context, file: File, mimeType: String, myIp: String): String {
        ensureStarted(context.applicationContext)
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        entries[token] = HostedMedia(token, null, file.absolutePath, mimeType, file.length())
        return "http://$myIp:${Protocol.STREAM_HTTP_PORT}/media/$token"
    }

    private fun ensureStarted(appContext: Context) {
        if (running && serverSocket?.isClosed == false) return
        running = true
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(Protocol.STREAM_HTTP_PORT))
        }
        serverSocket = server

        newScope.launch {
            while (running && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                launch {
                    handleClient(appContext, client)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        running = false
        entries.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope?.cancel()
        scope = null
    }

    private fun handleClient(context: Context, socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val rawHeader = readHeader(input) ?: return
            val lines = rawHeader.split("\r\n")
            val req = lines.firstOrNull().orEmpty().split(" ")
            if (req.size < 2) return
            val method = req[0].uppercase(Locale.ROOT)
            val path = req[1].substringBefore('?')
            val token = path.removePrefix("/media/").substringBefore('/')
            val entry = entries[token]

            val out = BufferedOutputStream(socket.getOutputStream(), 65536)
            if (entry == null || (method != "GET" && method != "HEAD")) {
                val msg = "Not found".toByteArray()
                out.write(
                    "HTTP/1.1 404 Not Found\r\nContent-Length: ${msg.size}\r\nConnection: close\r\n\r\n".toByteArray()
                )
                out.write(msg)
                out.flush()
                return
            }

            val totalSize = resolveSize(context, entry)
            val rangeHeader = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()

            var start = 0L
            var end = if (totalSize > 0L) totalSize - 1L else -1L
            var isPartial = false

            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true) && totalSize > 0L) {
                val spec = rangeHeader.substring(6).substringBefore(',').trim()
                val parts = spec.split('-')
                if (parts.size == 2) {
                    val reqStart = parts[0].toLongOrNull()
                    val reqEnd = parts[1].toLongOrNull()
                    if (reqStart != null) {
                        start = reqStart.coerceIn(0L, totalSize - 1L)
                        end = (reqEnd ?: (totalSize - 1L)).coerceIn(start, totalSize - 1L)
                        isPartial = true
                    } else if (reqEnd != null && reqEnd > 0L) {
                        start = (totalSize - reqEnd).coerceAtLeast(0L)
                        end = totalSize - 1L
                        isPartial = true
                    }
                }
            }

            val contentLength = if (end >= start && totalSize > 0L) (end - start + 1L) else totalSize
            val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
            val hdr = buildString {
                append(statusLine).append("\r\n")
                append("Content-Type: ").append(entry.mimeType.ifBlank { "application/octet-stream" }).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (contentLength >= 0L) append("Content-Length: ").append(contentLength).append("\r\n")
                if (isPartial && totalSize > 0L) {
                    append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(totalSize).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(hdr.toByteArray(Charsets.UTF_8))

            if (method == "HEAD") {
                out.flush()
                return
            }

            openStreamAt(context, entry, start).use { stream ->
                if (stream == null) return
                val buf = ByteArray(65536)
                var remaining = if (contentLength > 0L) contentLength else Long.MAX_VALUE
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val r = stream.read(buf, 0, toRead)
                    if (r == -1) break
                    out.write(buf, 0, r)
                    remaining -= r
                }
                out.flush()
            }
        } catch (_: Exception) {
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun resolveSize(context: Context, entry: HostedMedia): Long {
        if (entry.fileSize > 0L) return entry.fileSize
        if (entry.filePath != null) return File(entry.filePath).length()
        val uri = entry.uriString?.let(Uri::parse) ?: return -1L
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun openStreamAt(context: Context, entry: HostedMedia, offset: Long): InputStream? {
        if (entry.filePath != null) {
            val fis = FileInputStream(File(entry.filePath))
            if (offset > 0L) fis.channel.position(offset)
            return BufferedInputStream(fis, 65536)
        }
        val uri = entry.uriString?.let(Uri::parse) ?: return null
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
            val fis = ParcelFileDescriptor.AutoCloseInputStream(pfd)
            if (offset > 0L) {
                var skipped = 0L
                while (skipped < offset) {
                    val s = fis.skip(offset - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
            }
            return BufferedInputStream(fis, 65536)
        }
        val raw = context.contentResolver.openInputStream(uri) ?: return null
        if (offset > 0L) {
            var skipped = 0L
            while (skipped < offset) {
                val s = raw.skip(offset - skipped)
                if (s <= 0L) break
                skipped += s
            }
        }
        return BufferedInputStream(raw, 65536)
    }

    private fun readHeader(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var p1 = 0
        var p2 = 0
        var p3 = 0
        while (baos.size() < 16384) {
            val b = input.read()
            if (b == -1) break
            baos.write(b)
            if (p3 == '\r'.code && p2 == '\n'.code && p1 == '\r'.code && b == '\n'.code) {
                return baos.toString("UTF-8").trimEnd('\r', '\n')
            }
            p3 = p2
            p2 = p1
            p1 = b
        }
        return null
    }
}
