package com.felipe.localdrop.dlna

import android.content.Context
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.util.Log
import com.felipe.localdrop.media.MediaPlaybackController
import com.felipe.localdrop.network.Protocol
import com.felipe.localdrop.ui.MediaPlayerActivity
import com.felipe.localdrop.util.DeviceUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.UUID

/**
 * Pure-Kotlin UPnP/DLNA MediaRenderer:1 server designed for minimal idle RAM/CPU on TVs and projectors.
 * Includes complete UPnP SCPD argument/state tables and chunked/100-continue HTTP handling so
 * Web Video Caster, BubbleUPnP, VLC, and Android DLNA apps can Play/Pause/Seek/Stop reliably.
 */
class DlnaRendererServer(private val context: Context) {

    private var scope: CoroutineScope? = null
    private var httpServer: ServerSocket? = null
    private var ssdpSocket: MulticastSocket? = null
    private var announceJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var running = false

    private val udn: String by lazy {
        val raw = DeviceUtils.getDeviceId(context).ifBlank { UUID.randomUUID().toString() }
        "uuid:${UUID.nameUUIDFromBytes("localdrop-dlna-$raw".toByteArray())}"
    }

    fun start() {
        if (running) return
        running = true
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope

        acquireMulticastLock()
        newScope.launch { runHttpServer() }
        newScope.launch { runSsdpListener() }
        announceJob = newScope.launch {
            delay(400)
            while (isActive && running) {
                sendSsdpNotify("ssdp:alive")
                delay(30_000L)
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        announceJob?.cancel()
        announceJob = null
        try {
            Thread { runCatching { sendSsdpNotify("ssdp:byebye") } }.start()
        } catch (_: Exception) {
        }
        runCatching { ssdpSocket?.close() }
        ssdpSocket = null
        runCatching { httpServer?.close() }
        httpServer = null
        scope?.cancel()
        scope = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                multicastLock = wm.createMulticastLock("LocalDrop:DLNA").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun getPrimaryIp(): String {
        return DeviceUtils.getLocalIpAddresses().firstOrNull() ?: "127.0.0.1"
    }

    private fun locationUrl(ip: String = getPrimaryIp()): String {
        return "http://$ip:${Protocol.DLNA_HTTP_PORT}/description.xml"
    }

    private fun runSsdpListener() {
        try {
            val sock = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(Protocol.SSDP_PORT))
            }
            ssdpSocket = sock

            val group = InetAddress.getByName(Protocol.SSDP_MULTICAST_ADDR)
            val nif = runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .firstOrNull { iface ->
                        runCatching {
                            iface.isUp && !iface.isLoopback && iface.supportsMulticast() &&
                                iface.inetAddresses.toList().any { it is Inet4Address && it.isSiteLocalAddress }
                        }.getOrDefault(false)
                    }
            }.getOrNull()

            if (nif != null) {
                runCatching { sock.joinGroup(InetSocketAddress(group, Protocol.SSDP_PORT), nif) }
            } else {
                @Suppress("DEPRECATION")
                runCatching { sock.joinGroup(group) }
            }

            val buf = ByteArray(4096)
            while (running && !sock.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(packet)
                } catch (_: Exception) {
                    break
                }

                val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                if (!msg.startsWith("M-SEARCH", ignoreCase = true)) continue

                val st = extractHeader(msg, "ST") ?: continue
                val targets = matchedTargets(st)
                if (targets.isEmpty()) continue

                val senderAddr = packet.socketAddress
                val localIp = findLocalIpForPeer(packet.address) ?: getPrimaryIp()
                val loc = locationUrl(localIp)

                scope?.launch {
                    try {
                        DatagramSocket().use { replySock ->
                            targets.forEach { nt ->
                                val usn = if (nt == udn) udn else "$udn::$nt"
                                val response = buildString {
                                    append("HTTP/1.1 200 OK\r\n")
                                    append("CACHE-CONTROL: max-age=120\r\n")
                                    append("EXT:\r\n")
                                    append("LOCATION: ").append(loc).append("\r\n")
                                    append("SERVER: Android/").append(android.os.Build.VERSION.RELEASE)
                                        .append(" UPnP/1.0 LocalDrop/1.0\r\n")
                                    append("ST: ").append(nt).append("\r\n")
                                    append("USN: ").append(usn).append("\r\n\r\n")
                                }.toByteArray(Charsets.UTF_8)
                                replySock.send(DatagramPacket(response, response.size, senderAddr))
                                delay(20)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun matchedTargets(st: String): List<String> {
        val normalized = st.trim()
        return when {
            normalized.equals("ssdp:all", ignoreCase = true) -> ADVERTISED_TYPES
            normalized == udn -> listOf(udn)
            ADVERTISED_TYPES.any { it.equals(normalized, ignoreCase = true) } ->
                listOf(ADVERTISED_TYPES.first { it.equals(normalized, ignoreCase = true) })
            else -> emptyList()
        }
    }

    private fun sendSsdpNotify(nts: String) {
        val loc = locationUrl()
        runCatching {
            val group = InetAddress.getByName(Protocol.SSDP_MULTICAST_ADDR)
            DatagramSocket().use { sock ->
                ADVERTISED_TYPES.forEach { nt ->
                    val usn = if (nt == udn) udn else "$udn::$nt"
                    val msg = buildString {
                        append("NOTIFY * HTTP/1.1\r\n")
                        append("HOST: ").append(Protocol.SSDP_MULTICAST_ADDR).append(":").append(Protocol.SSDP_PORT).append("\r\n")
                        append("CACHE-CONTROL: max-age=120\r\n")
                        append("LOCATION: ").append(loc).append("\r\n")
                        append("NT: ").append(nt).append("\r\n")
                        append("NTS: ").append(nts).append("\r\n")
                        append("SERVER: Android/").append(android.os.Build.VERSION.RELEASE)
                            .append(" UPnP/1.0 LocalDrop/1.0\r\n")
                        append("USN: ").append(usn).append("\r\n\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    sock.send(DatagramPacket(msg, msg.size, group, Protocol.SSDP_PORT))
                }
            }
        }
    }

    private fun runHttpServer() {
        try {
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(Protocol.DLNA_HTTP_PORT))
            }
            httpServer = server

            while (running && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                scope?.launch {
                    handleHttpClient(client)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun handleHttpClient(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val out = BufferedOutputStream(socket.getOutputStream())
            val rawHeader = readHttpHeader(input) ?: return
            val lines = rawHeader.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty().split(" ")
            if (requestLine.size < 2) return

            val method = requestLine[0].uppercase(Locale.ROOT)
            val path = requestLine[1].substringBefore('?')
            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    headers[lines[i].substring(0, idx).trim().lowercase(Locale.ROOT)] =
                        lines[i].substring(idx + 1).trim()
                }
            }

            if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
            }

            val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
            val body = if (isChunked) {
                readChunkedBody(input)
            } else {
                val contentLen = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 256 * 1024) ?: 0
                val bodyBytes = ByteArray(contentLen)
                var offset = 0
                while (offset < contentLen) {
                    val r = input.read(bodyBytes, offset, contentLen - offset)
                    if (r <= 0) break
                    offset += r
                }
                String(bodyBytes, 0, offset, Charsets.UTF_8)
            }

            val responseBody: String
            var status = "200 OK"
            var contentType = "text/xml; charset=utf-8"

            when {
                method == "GET" && path == "/description.xml" -> {
                    responseBody = buildDeviceDescriptionXml()
                }
                method == "GET" && path == "/AVTransport/scpd.xml" -> {
                    responseBody = AV_TRANSPORT_SCPD
                }
                method == "GET" && path == "/RenderingControl/scpd.xml" -> {
                    responseBody = RENDERING_CONTROL_SCPD
                }
                method == "GET" && path == "/ConnectionManager/scpd.xml" -> {
                    responseBody = CONNECTION_MANAGER_SCPD
                }
                method == "SUBSCRIBE" || method == "UNSUBSCRIBE" -> {
                    val hdr = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("SID: uuid:").append(UUID.randomUUID()).append("\r\n")
                        append("TIMEOUT: Second-1800\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.UTF_8))
                    out.flush()
                    return
                }
                method == "POST" && path.startsWith("/AVTransport/control") -> {
                    val soapAction = resolveSoapAction(headers, body)
                    responseBody = handleAvTransport(soapAction, body)
                }
                method == "POST" && path.startsWith("/RenderingControl/control") -> {
                    val soapAction = resolveSoapAction(headers, body)
                    responseBody = handleRenderingControl(soapAction, body)
                }
                method == "POST" && path.startsWith("/ConnectionManager/control") -> {
                    val soapAction = resolveSoapAction(headers, body)
                    responseBody = handleConnectionManager(soapAction)
                }
                else -> {
                    status = "404 Not Found"
                    contentType = "text/plain; charset=utf-8"
                    responseBody = "Not found"
                }
            }

            val bytes = responseBody.toByteArray(Charsets.UTF_8)
            val hdr = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
                append("EXT:\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(hdr.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        } catch (e: Exception) {
            Log.d(TAG, "HTTP handler error: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun resolveSoapAction(headers: Map<String, String>, body: String): String {
        val fromHeader = headers["soapaction"]?.trim('"', ' ')?.substringAfterLast('#').orEmpty()
        if (fromHeader.isNotBlank()) return fromHeader
        val m = Regex("""<(?:\w+:)?Body>\s*<(?:\w+:)?([A-Za-z0-9_]+)""").find(body)
        return m?.groupValues?.get(1).orEmpty()
    }

    private fun readChunkedBody(input: BufferedInputStream): String {
        val baos = ByteArrayOutputStream()
        while (baos.size() < 256 * 1024) {
            val sizeLine = readAsciiLine(input)?.substringBefore(';')?.trim() ?: break
            val chunkSize = sizeLine.toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            var remaining = chunkSize
            val buf = ByteArray(4096)
            while (remaining > 0) {
                val r = input.read(buf, 0, minOf(buf.size, remaining))
                if (r <= 0) break
                baos.write(buf, 0, r)
                remaining -= r
            }
            readAsciiLine(input) // consume trailing CRLF after chunk
        }
        return baos.toString("UTF-8")
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 2048) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun handleAvTransport(action: String, body: String): String {
        Log.d(TAG, "AVTransport action=$action")
        val ns = "urn:schemas-upnp-org:service:AVTransport:1"
        return when (action) {
            "SetAVTransportURI", "SetNextAVTransportURI" -> {
                val rawUri = extractXmlTag(body, if (action == "SetAVTransportURI") "CurrentURI" else "NextURI").orEmpty()
                val meta = extractXmlTag(body, if (action == "SetAVTransportURI") "CurrentURIMetaData" else "NextURIMetaData").orEmpty()
                val unescapedUrl = xmlUnescape(rawUri).trim()
                val unescapedMeta = xmlUnescape(meta)
                val title = extractXmlTag(unescapedMeta, "title")
                    ?.let(::xmlUnescape)
                    ?.ifBlank { null }
                    ?: unescapedUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Vídeo DLNA" }

                if (unescapedUrl.isNotBlank()) {
                    val guessedMime = guessDlnaMime(unescapedUrl, unescapedMeta)
                    MediaPlaybackController.setPendingMedia(unescapedUrl, title, guessedMime, "DLNA")
                    MediaPlayerActivity.launchMedia(context, unescapedUrl, title, guessedMime, "DLNA")
                }
                soapEnvelope(ns, "${action}Response", "")
            }
            "Play" -> {
                val curUrl = MediaPlaybackController.currentUrl
                if (curUrl.isNotBlank() && MediaPlaybackController.transportState == MediaPlaybackController.TransportState.STOPPED) {
                    MediaPlayerActivity.launchMedia(
                        context,
                        curUrl,
                        MediaPlaybackController.currentTitle,
                        MediaPlaybackController.currentMimeType,
                        "DLNA"
                    )
                } else {
                    MediaPlaybackController.requestPlay()
                }
                soapEnvelope(ns, "PlayResponse", "")
            }
            "Pause" -> {
                MediaPlaybackController.requestPause()
                soapEnvelope(ns, "PauseResponse", "")
            }
            "Stop" -> {
                MediaPlaybackController.requestStop()
                soapEnvelope(ns, "StopResponse", "")
            }
            "Seek" -> {
                val target = extractXmlTag(body, "Target").orEmpty()
                val ms = parseTimeMs(target)
                MediaPlaybackController.requestSeek(ms)
                soapEnvelope(ns, "SeekResponse", "")
            }
            "GetTransportInfo" -> {
                val stateStr = when (MediaPlaybackController.transportState) {
                    MediaPlaybackController.TransportState.PLAYING -> "PLAYING"
                    MediaPlaybackController.TransportState.PAUSED_PLAYBACK -> "PAUSED_PLAYBACK"
                    MediaPlaybackController.TransportState.TRANSITIONING -> "TRANSITIONING"
                    MediaPlaybackController.TransportState.STOPPED -> "STOPPED"
                }
                soapEnvelope(
                    ns,
                    "GetTransportInfoResponse",
                    "<CurrentTransportState>$stateStr</CurrentTransportState>" +
                        "<CurrentTransportStatus>OK</CurrentTransportStatus>" +
                        "<CurrentSpeed>1</CurrentSpeed>"
                )
            }
            "GetPositionInfo" -> {
                val dur = formatDuration(MediaPlaybackController.durationMs)
                val pos = formatDuration(MediaPlaybackController.positionMs)
                val uri = xmlEscape(MediaPlaybackController.currentUrl)
                soapEnvelope(
                    ns,
                    "GetPositionInfoResponse",
                    "<Track>1</Track>" +
                        "<TrackDuration>$dur</TrackDuration>" +
                        "<TrackMetaData></TrackMetaData>" +
                        "<TrackURI>$uri</TrackURI>" +
                        "<RelTime>$pos</RelTime>" +
                        "<AbsTime>$pos</AbsTime>" +
                        "<RelCount>2147483647</RelCount>" +
                        "<AbsCount>2147483647</AbsCount>"
                )
            }
            "GetMediaInfo" -> {
                val dur = formatDuration(MediaPlaybackController.durationMs)
                val uri = xmlEscape(MediaPlaybackController.currentUrl)
                soapEnvelope(
                    ns,
                    "GetMediaInfoResponse",
                    "<NrTracks>1</NrTracks>" +
                        "<MediaDuration>$dur</MediaDuration>" +
                        "<CurrentURI>$uri</CurrentURI>" +
                        "<CurrentURIMetaData></CurrentURIMetaData>" +
                        "<NextURI></NextURI>" +
                        "<NextURIMetaData></NextURIMetaData>" +
                        "<PlayMedium>NETWORK</PlayMedium>" +
                        "<RecordMedium>NOT_IMPLEMENTED</RecordMedium>" +
                        "<WriteStatus>NOT_IMPLEMENTED</WriteStatus>"
                )
            }
            "GetCurrentTransportActions" -> {
                soapEnvelope(
                    ns,
                    "GetCurrentTransportActionsResponse",
                    "<Actions>Play,Pause,Stop,Seek</Actions>"
                )
            }
            else -> soapEnvelope(ns, "${action}Response", "")
        }
    }

    private fun handleRenderingControl(action: String, body: String): String {
        val ns = "urn:schemas-upnp-org:service:RenderingControl:1"
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxVol = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 8
        val pct = ((curVol * 100f) / maxVol).toInt().coerceIn(0, 100)

        return when (action) {
            "GetVolume" -> soapEnvelope(ns, "GetVolumeResponse", "<CurrentVolume>$pct</CurrentVolume>")
            "SetVolume" -> {
                val desired = extractXmlTag(body, "DesiredVolume")?.toIntOrNull()?.coerceIn(0, 100)
                if (desired != null && am != null) {
                    val targetStream = ((desired / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStream, 0)
                }
                soapEnvelope(ns, "SetVolumeResponse", "")
            }
            "GetMute" -> {
                val muted = if (curVol == 0) 1 else 0
                soapEnvelope(ns, "GetMuteResponse", "<CurrentMute>$muted</CurrentMute>")
            }
            "SetMute" -> {
                val mute = extractXmlTag(body, "DesiredMute") == "1" ||
                    extractXmlTag(body, "DesiredMute").equals("true", ignoreCase = true)
                am?.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                    0
                )
                soapEnvelope(ns, "SetMuteResponse", "")
            }
            else -> soapEnvelope(ns, "${action}Response", "")
        }
    }

    private fun handleConnectionManager(action: String): String {
        val ns = "urn:schemas-upnp-org:service:ConnectionManager:1"
        return when (action) {
            "GetProtocolInfo" -> {
                val sink = "http-get:*:video/*:*,http-get:*:video/mp4:*,http-get:*:video/x-matroska:*," +
                    "http-get:*:application/x-mpegURL:*,http-get:*:audio/*:*,http-get:*:image/*:*"
                soapEnvelope(ns, "GetProtocolInfoResponse", "<Source></Source><Sink>$sink</Sink>")
            }
            "GetCurrentConnectionIDs" -> soapEnvelope(ns, "GetCurrentConnectionIDsResponse", "<ConnectionIDs>0</ConnectionIDs>")
            "GetCurrentConnectionInfo" -> soapEnvelope(
                ns,
                "GetCurrentConnectionInfoResponse",
                "<RcsID>0</RcsID><AVTransportID>0</AVTransportID><ProtocolInfo></ProtocolInfo>" +
                    "<PeerConnectionManager></PeerConnectionManager><PeerConnectionID>-1</PeerConnectionID>" +
                    "<Direction>Input</Direction><Status>OK</Status>"
            )
            else -> soapEnvelope(ns, "${action}Response", "")
        }
    }

    private fun buildDeviceDescriptionXml(): String {
        val localDropName = DeviceUtils.getDeviceName(context)
        val friendlyName = xmlEscape("$localDropName (LocalDrop)")
        val modelName = xmlEscape(localDropName)
        return """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>$friendlyName</friendlyName>
    <manufacturer>LocalDrop</manufacturer>
    <modelName>$modelName</modelName>
    <UDN>$udn</UDN>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
        <SCPDURL>/AVTransport/scpd.xml</SCPDURL>
        <controlURL>/AVTransport/control</controlURL>
        <eventSubURL>/AVTransport/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
        <SCPDURL>/RenderingControl/scpd.xml</SCPDURL>
        <controlURL>/RenderingControl/control</controlURL>
        <eventSubURL>/RenderingControl/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>
        <SCPDURL>/ConnectionManager/scpd.xml</SCPDURL>
        <controlURL>/ConnectionManager/control</controlURL>
        <eventSubURL>/ConnectionManager/event</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>"""
    }

    private fun soapEnvelope(ns: String, tag: String, inner: String): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body><u:$tag xmlns:u="$ns">$inner</u:$tag></s:Body>
</s:Envelope>"""
    }

    private fun readHttpHeader(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev1 = 0
        var prev2 = 0
        var prev3 = 0
        while (baos.size() < 16384) {
            val b = input.read()
            if (b == -1) break
            baos.write(b)
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                return baos.toString("UTF-8").trimEnd('\r', '\n')
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        return if (baos.size() > 0) baos.toString("UTF-8") else null
    }

    private fun extractHeader(msg: String, name: String): String? {
        return msg.lineSequence()
            .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
    }

    private fun extractXmlTag(xml: String, localName: String): String? {
        val regex = Regex("<(?:[a-zA-Z0-9_]+:)?$localName(?:\\s[^>]*)?>(.*?)</(?:[a-zA-Z0-9_]+:)?$localName>", RegexOption.DOT_MATCHES_ALL)
        return regex.find(xml)?.groupValues?.get(1)
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun xmlUnescape(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")

    private fun parseTimeMs(str: String): Long {
        val parts = str.trim().split(':')
        if (parts.size != 3) return (str.toLongOrNull() ?: 0L) * 1000L
        val h = parts[0].toLongOrNull() ?: 0L
        val m = parts[1].toLongOrNull() ?: 0L
        val s = parts[2].substringBefore('.').toLongOrNull() ?: 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun guessDlnaMime(url: String, meta: String): String {
        val lower = (url + " " + meta).lowercase(Locale.ROOT)
        return when {
            lower.contains("image/") || url.matches(Regex(".*\\.(jpg|jpeg|png|webp|gif|bmp)(\\?.*)?$", RegexOption.IGNORE_CASE)) -> "image/*"
            lower.contains("audio/") || url.matches(Regex(".*\\.(mp3|aac|flac|wav|ogg|m4a)(\\?.*)?$", RegexOption.IGNORE_CASE)) -> "audio/*"
            else -> "video/*"
        }
    }

    private fun findLocalIpForPeer(peer: InetAddress?): String? {
        val peerBytes = (peer as? Inet4Address)?.address ?: return null
        return DeviceUtils.getLocalIpAddresses().firstOrNull { candidate ->
            runCatching {
                val cBytes = InetAddress.getByName(candidate).address
                cBytes.size == 4 && cBytes[0] == peerBytes[0] && cBytes[1] == peerBytes[1] && cBytes[2] == peerBytes[2]
            }.getOrDefault(false)
        }
    }

    companion object {
        private const val TAG = "LocalDropDLNA"

        private val ADVERTISED_TYPES = listOf(
            "upnp:rootdevice",
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "urn:schemas-upnp-org:service:AVTransport:1",
            "urn:schemas-upnp-org:service:RenderingControl:1",
            "urn:schemas-upnp-org:service:ConnectionManager:1"
        )

        private const val AV_TRANSPORT_SCPD = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>SetAVTransportURI</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>CurrentURI</name><direction>in</direction><relatedStateVariable>AVTransportURI</relatedStateVariable></argument>
      <argument><name>CurrentURIMetaData</name><direction>in</direction><relatedStateVariable>AVTransportURIMetaData</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>Play</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Speed</name><direction>in</direction><relatedStateVariable>TransportPlaySpeed</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>Pause</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>Stop</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>Seek</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Unit</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SeekMode</relatedStateVariable></argument>
      <argument><name>Target</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SeekTarget</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetTransportInfo</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>CurrentTransportState</name><direction>out</direction><relatedStateVariable>TransportState</relatedStateVariable></argument>
      <argument><name>CurrentTransportStatus</name><direction>out</direction><relatedStateVariable>TransportStatus</relatedStateVariable></argument>
      <argument><name>CurrentSpeed</name><direction>out</direction><relatedStateVariable>TransportPlaySpeed</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetPositionInfo</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Track</name><direction>out</direction><relatedStateVariable>CurrentTrack</relatedStateVariable></argument>
      <argument><name>TrackDuration</name><direction>out</direction><relatedStateVariable>CurrentTrackDuration</relatedStateVariable></argument>
      <argument><name>TrackMetaData</name><direction>out</direction><relatedStateVariable>CurrentTrackMetaData</relatedStateVariable></argument>
      <argument><name>TrackURI</name><direction>out</direction><relatedStateVariable>CurrentTrackURI</relatedStateVariable></argument>
      <argument><name>RelTime</name><direction>out</direction><relatedStateVariable>RelativeTimePosition</relatedStateVariable></argument>
      <argument><name>AbsTime</name><direction>out</direction><relatedStateVariable>AbsoluteTimePosition</relatedStateVariable></argument>
      <argument><name>RelCount</name><direction>out</direction><relatedStateVariable>RelativeCounterPosition</relatedStateVariable></argument>
      <argument><name>AbsCount</name><direction>out</direction><relatedStateVariable>AbsoluteCounterPosition</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetMediaInfo</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>NrTracks</name><direction>out</direction><relatedStateVariable>NumberOfTracks</relatedStateVariable></argument>
      <argument><name>MediaDuration</name><direction>out</direction><relatedStateVariable>CurrentMediaDuration</relatedStateVariable></argument>
      <argument><name>CurrentURI</name><direction>out</direction><relatedStateVariable>AVTransportURI</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetCurrentTransportActions</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Actions</name><direction>out</direction><relatedStateVariable>CurrentTransportActions</relatedStateVariable></argument>
    </argumentList></action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="no"><name>TransportState</name><dataType>string</dataType><allowedValueList><allowedValue>STOPPED</allowedValue><allowedValue>PLAYING</allowedValue><allowedValue>PAUSED_PLAYBACK</allowedValue><allowedValue>TRANSITIONING</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>TransportStatus</name><dataType>string</dataType><allowedValueList><allowedValue>OK</allowedValue><allowedValue>ERROR_OCCURRED</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>TransportPlaySpeed</name><dataType>string</dataType><allowedValueList><allowedValue>1</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>AVTransportURI</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>AVTransportURIMetaData</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrack</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrackDuration</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrackMetaData</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrackURI</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentMediaDuration</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>NumberOfTracks</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>RelativeTimePosition</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>AbsoluteTimePosition</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>RelativeCounterPosition</name><dataType>i4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>AbsoluteCounterPosition</name><dataType>i4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTransportActions</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_InstanceID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SeekMode</name><dataType>string</dataType><allowedValueList><allowedValue>REL_TIME</allowedValue><allowedValue>ABS_TIME</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SeekTarget</name><dataType>string</dataType></stateVariable>
  </serviceStateTable>
</scpd>"""

        private const val RENDERING_CONTROL_SCPD = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>GetVolume</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
      <argument><name>CurrentVolume</name><direction>out</direction><relatedStateVariable>Volume</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>SetVolume</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
      <argument><name>DesiredVolume</name><direction>in</direction><relatedStateVariable>Volume</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetMute</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
      <argument><name>CurrentMute</name><direction>out</direction><relatedStateVariable>Mute</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>SetMute</name><argumentList>
      <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
      <argument><name>DesiredMute</name><direction>in</direction><relatedStateVariable>Mute</relatedStateVariable></argument>
    </argumentList></action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="no"><name>Volume</name><dataType>ui2</dataType><allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange></stateVariable>
    <stateVariable sendEvents="no"><name>Mute</name><dataType>boolean</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_InstanceID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Channel</name><dataType>string</dataType><allowedValueList><allowedValue>Master</allowedValue></allowedValueList></stateVariable>
  </serviceStateTable>
</scpd>"""

        private const val CONNECTION_MANAGER_SCPD = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>GetProtocolInfo</name><argumentList>
      <argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument>
      <argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetCurrentConnectionIDs</name><argumentList>
      <argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument>
    </argumentList></action>
    <action><name>GetCurrentConnectionInfo</name><argumentList>
      <argument><name>ConnectionID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>
      <argument><name>RcsID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_RcsID</relatedStateVariable></argument>
      <argument><name>AVTransportID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_AVTransportID</relatedStateVariable></argument>
      <argument><name>ProtocolInfo</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ProtocolInfo</relatedStateVariable></argument>
      <argument><name>Direction</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Direction</relatedStateVariable></argument>
      <argument><name>Status</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionStatus</relatedStateVariable></argument>
    </argumentList></action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="no"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionID</name><dataType>i4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_RcsID</name><dataType>i4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_AVTransportID</name><dataType>i4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Direction</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionStatus</name><dataType>string</dataType></stateVariable>
  </serviceStateTable>
</scpd>"""
    }
}
