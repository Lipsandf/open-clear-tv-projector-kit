package app.libremotetvservice.protocol

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * TV-side pairing server on port 6467 ("Polo"), compatible with Google's Android TV Remote Service v2
 * and Libremote's [PairingSession]. Used on AOSP TVs/projectors that do not ship Google's remote service.
 */
class TvPairingServer(
    private val identity: ClientIdentity,
    private val deviceName: String,
    private val handler: Handler,
    private val port: Int = PAIRING_PORT,
) : Closeable {

    interface Handler {
        fun onShowPairingCode(sessionId: Int, clientName: String, code: String)
        fun onHidePairingCode(sessionId: Int)
        fun onPaired(clientPin: String, clientName: String)
        fun onFailed(error: Throwable) {}
    }

    private val nextSessionId = AtomicInteger(1)
    private val random = SecureRandom()
    @Volatile private var server: ServerSocket? = null
    private val activeSockets = CopyOnWriteArrayList<Socket>()

    fun start(address: InetSocketAddress = InetSocketAddress(port)) {
        if (server != null) return
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(address)
        } catch (e: IOException) {
            socket.close()
            throw e
        }
        server = socket
        Thread({ accept(socket) }, "tv-pairing-accept").start()
    }

    override fun close() {
        server?.let { runCatching { it.close() } }
        server = null
        activeSockets.forEach { runCatching { it.close() } }
        activeSockets.clear()
    }

    fun cancelSession(sessionId: Int) {
        // Closing active pairing sockets aborts waiting sessions cleanly.
        activeSockets.forEach { runCatching { it.close() } }
        handler.onHidePairingCode(sessionId)
    }

    private fun accept(server: ServerSocket) {
        while (!server.isClosed) {
            val raw = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            activeSockets += raw
            Thread({
                try {
                    serve(raw)
                } catch (e: Throwable) {
                    handler.onFailed(e)
                } finally {
                    activeSockets -= raw
                    runCatching { raw.close() }
                }
            }, "tv-pairing-client").start()
        }
    }

    private fun serve(raw: Socket) {
        raw.tcpNoDelay = true
        raw.soTimeout = HANDSHAKE_TIMEOUT_MS
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(arrayOf(Tls.KeyManager(identity)), arrayOf(AcceptAnyRsaClientTrustManager()), random)
        }
        val socket = sslContext.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket
        socket.useClientMode = false
        socket.needClientAuth = true
        socket.enabledProtocols = listOf("TLSv1.3", "TLSv1.2").filter { it in socket.supportedProtocols }.toTypedArray()
        socket.enabledCipherSuites = socket.supportedCipherSuites.filterNot { it.contains("_CBC_") }.toTypedArray()
        socket.startHandshake()

        val clientCert = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw PairingException("Phone sent no certificate")
        val input = BufferedInputStream(socket.inputStream)
        val output = socket.outputStream
        val sessionId = nextSessionId.getAndIncrement()
        var shownCode = false

        try {
            val req = readExpected(input, Polo.PAIRING_REQUEST)
            val clientName = req.string(2)?.trim()?.takeIf { it.isNotEmpty() } ?: "Libremote"
            sendOk(output, Polo.PAIRING_REQUEST_ACK, ProtoWriter().string(1, deviceName))

            readExpected(input, Polo.OPTIONS)
            val optionsResp = ProtoWriter()
                .message(1, Polo.encoding())
                .message(2, Polo.encoding())
                .int(3, ROLE_OUTPUT)
            sendOk(output, Polo.OPTIONS, optionsResp)

            readExpected(input, Polo.CONFIGURATION)
            sendOk(output, Polo.CONFIGURATION_ACK, ProtoWriter())

            val nonce = ByteArray(2).also(random::nextBytes)
            val expectedSecret = computePairingSecret(clientCert, identity.certificate, nonce)
            val code = "%02X%02X%02X".format(expectedSecret[0], nonce[0], nonce[1])

            shownCode = true
            handler.onShowPairingCode(sessionId, clientName, code)

            raw.soTimeout = CODE_WAIT_TIMEOUT_MS
            val secretMsg = readExpected(input, Polo.SECRET)
            val provided = secretMsg.bytes(1) ?: ByteArray(0)

            if (!MessageDigest.isEqual(provided, expectedSecret)) {
                sendStatus(output, Polo.STATUS_BAD_SECRET)
                return
            }

            val clientPin = publicKeyPin(clientCert)
            handler.onPaired(clientPin, clientName)
            sendOk(output, Polo.SECRET_ACK, ProtoWriter().bytes(1, expectedSecret))
        } finally {
            if (shownCode) handler.onHidePairingCode(sessionId)
        }
    }

    private fun readExpected(input: BufferedInputStream, expectedField: Int): ProtoMessage {
        val data = input.readDelimited() ?: throw PairingException("Phone ended pairing")
        val outer = ProtoMessage.parse(data)
        val status = outer.int(2)
        if (status != Polo.STATUS_OK) throw PairingException("Phone pairing status $status", status)
        return outer.message(expectedField) ?: throw PairingException("Expected pairing field $expectedField, got ${outer.fieldNumbers}")
    }

    private fun sendOk(output: OutputStream, type: Int, payload: ProtoWriter) {
        val msg = ProtoWriter().int(1, Polo.VERSION).int(2, Polo.STATUS_OK).message(type, payload)
        output.writeDelimited(msg.toByteArray())
    }

    private fun sendStatus(output: OutputStream, status: Int) {
        val msg = ProtoWriter().int(1, Polo.VERSION).int(2, status)
        output.writeDelimited(msg.toByteArray())
    }

    private class AcceptAnyRsaClientTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = chain?.firstOrNull() ?: throw CertificateException("No client certificate")
            if (cert.publicKey !is RSAPublicKey) throw CertificateException("Client key must be RSA")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("Server mode only")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private const val ROLE_OUTPUT = 2
        private const val HANDSHAKE_TIMEOUT_MS = 15_000
        private const val CODE_WAIT_TIMEOUT_MS = 120_000

        fun computePairingSecret(client: X509Certificate, server: X509Certificate, nonce: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            for (certificate in listOf(client, server)) {
                val key = certificate.publicKey as? RSAPublicKey ?: throw PairingException("Pairing needs RSA keys")
                digest.update(key.modulus.magnitude())
                digest.update(key.publicExponent.magnitude())
            }
            digest.update(nonce)
            return digest.digest()
        }

        private fun BigInteger.magnitude(): ByteArray {
            val bytes = abs().toByteArray()
            val start = bytes.indexOfFirst { it != 0.toByte() }.let { if (it < 0) bytes.size else it }
            return bytes.copyOfRange(start, bytes.size)
        }
    }
}

/**
 * TV-side remote control server on port 6466, compatible with Android TV Remote v2 ([RemoteConnection]).
 */
class TvRemoteServer(
    private val identity: ClientIdentity,
    private val isClientPaired: (String) -> Boolean,
    private val deviceModel: String,
    private val deviceManufacturer: String,
    private val osVersion: String,
    private val serviceVersion: String,
    private val handler: Handler,
    private val port: Int = REMOTE_PORT,
) : Closeable {

    data class VolumeInfo(
        val level: Int,
        val max: Int,
        val muted: Boolean,
    )

    data class ImeSnapshot(
        val fieldId: Int,
        val inputType: Int,
        val imeOptions: Int,
        val hint: String?,
        val label: String?,
        val packageName: String?,
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
    )

    interface Handler {
        fun getVolume(): VolumeInfo
        fun getImeSnapshot(): ImeSnapshot
        fun onKeyInject(keyCode: Int, direction: Int)
        fun onAdjustVolume(direction: Int)
        fun onSetVolume(level: Int)
        fun onImeKeyInject(keyCode: Int) {}
        fun onImeBatchEdit(fieldId: Int, counter: Int, edits: List<ProtoMessage>)
        fun onMouseEvent(action: Int, dx: Int, dy: Int) {}
        fun onAppLink(url: String, packageName: String?, storePageIfMissing: Boolean): Boolean
        fun onClientConnected(pin: String) {}
        fun onClientDisconnected(pin: String) {}
        fun onFailed(error: Throwable) {}
    }

    @Volatile private var server: ServerSocket? = null
    private val sessions = CopyOnWriteArrayList<ClientSession>()
    private val textCounter = AtomicInteger(1)

    fun start(address: InetSocketAddress = InetSocketAddress(port)) {
        if (server != null) return
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(address)
        } catch (e: IOException) {
            socket.close()
            throw e
        }
        server = socket
        Thread({ accept(socket) }, "tv-remote-accept").start()
    }

    override fun close() {
        server?.let { runCatching { it.close() } }
        server = null
        sessions.forEach { it.close() }
        sessions.clear()
    }

    fun disconnectClient(pin: String) {
        sessions.filter { it.pin == pin }.forEach { it.close() }
    }

    fun broadcastVolume(volume: VolumeInfo) {
        val msg = buildVolumeMessage(volume)
        sessions.forEach { it.sendRaw(Remote.VOLUME, msg) }
    }

    fun broadcastImeField(snapshot: ImeSnapshot) {
        val counter = textCounter.incrementAndGet()
        val msg = buildImeFieldMessage(snapshot, counter)
        sessions.forEach {
            it.sendRaw(Remote.IME_FIELD, msg)
            it.sendRaw(Remote.IME_SHOW, ProtoWriter().bool(1, snapshot.inputType != 0).int(2, 0))
        }
    }

    fun broadcastImeText(text: String, selStart: Int, selEnd: Int, fromPhone: Boolean = false) {
        val counter = textCounter.incrementAndGet()
        val status = ProtoWriter()
            .int(1, counter)
            .string(2, text)
            .int(3, selStart)
            .int(4, selEnd)
        val msg = ProtoWriter()
            .bool(1, fromPhone)
            .message(2, status)
        sessions.forEach { it.sendRaw(Remote.IME_TEXT, msg) }
    }

    private fun accept(server: ServerSocket) {
        while (!server.isClosed) {
            val raw = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            Thread({
                var session: ClientSession? = null
                try {
                    session = openSession(raw)
                    sessions += session
                    handler.onClientConnected(session.pin)
                    session.runLoop()
                } catch (e: Throwable) {
                    handler.onFailed(e)
                } finally {
                    session?.let {
                        sessions -= it
                        it.close()
                        handler.onClientDisconnected(it.pin)
                    } ?: runCatching { raw.close() }
                }
            }, "tv-remote-client").start()
        }
    }

    private fun openSession(raw: Socket): ClientSession {
        raw.tcpNoDelay = true
        raw.soTimeout = HANDSHAKE_TIMEOUT_MS
        val trust = PairedPhonesTrustManager { isClientPaired(it) }
        val context = ReceiverTls.context(identity, trust)
        val socket = ReceiverTls.wrap(context, raw, client = false)
        socket.enabledCipherSuites = socket.supportedCipherSuites.filterNot { it.contains("_CBC_") }.toTypedArray()
        socket.startHandshake()
        val pin = ReceiverTls.peerKey(socket)
        if (!isClientPaired(pin)) {
            socket.close()
            throw CertificateException("Client is not paired")
        }
        return ClientSession(socket, pin)
    }

    private inner class ClientSession(
        private val socket: SSLSocket,
        val pin: String,
    ) : Closeable {
        private val writer: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "tv-remote-writer") }
        private val output = socket.outputStream
        @Volatile private var closed = false
        private val pingSeq = AtomicInteger(1)

        fun runLoop() {
            val offeredFeatures = Features.PING or Features.KEYS or Features.IME or Features.POWER or Features.VOLUME or Features.APP_LINKS or Features.MOUSE
            val deviceInfo = ProtoWriter()
                .string(1, deviceModel)
                .string(2, deviceManufacturer)
                .int(3, Remote.OS_ANDROID)
                .string(4, osVersion)
                .string(5, "app.libremotereceiver")
                .string(6, serviceVersion)
            sendRaw(Remote.CONFIGURE, ProtoWriter().int(1, offeredFeatures).message(2, deviceInfo))

            val input = BufferedInputStream(socket.inputStream)
            // Read client's CONFIGURE
            val configData = input.readDelimited() ?: return
            val configMsg = ProtoMessage.parse(configData)
            val clientConfig = configMsg.message(Remote.CONFIGURE) ?: return
            val activeFeatures = clientConfig.int(1) and offeredFeatures

            sendRaw(Remote.SET_ACTIVE, ProtoWriter().int(1, activeFeatures))

            // Read client's SET_ACTIVE
            val activeData = input.readDelimited() ?: return
            ProtoMessage.parse(activeData)

            socket.soTimeout = IDLE_TIMEOUT_MS
            sendRaw(Remote.POWER, ProtoWriter().bool(1, true))
            sendRaw(Remote.VOLUME, buildVolumeMessage(handler.getVolume()))
            val ime = handler.getImeSnapshot()
            sendRaw(Remote.IME_FIELD, buildImeFieldMessage(ime, textCounter.get()))

            val pingThread = Thread({
                while (!closed && !socket.isClosed) {
                    try {
                        Thread.sleep(PING_INTERVAL_MS)
                        if (!closed && !socket.isClosed) {
                            sendRaw(
                                Remote.PING_REQUEST,
                                ProtoWriter().int(1, pingSeq.getAndIncrement()).varint(2, System.currentTimeMillis())
                            )
                        }
                    } catch (_: InterruptedException) {
                        break
                    } catch (_: Exception) {
                        break
                    }
                }
            }, "tv-remote-ping").apply { start() }

            try {
                while (!closed) {
                    val data = input.readDelimited() ?: break
                    val msg = ProtoMessage.parse(data)
                    val type = msg.fieldNumbers.firstOrNull() ?: continue
                    val body = msg.message(type) ?: ProtoMessage.parse(ByteArray(0))
                    handleClientMessage(type, body)
                }
            } finally {
                closed = true
                pingThread.interrupt()
            }
        }

        private fun handleClientMessage(type: Int, body: ProtoMessage) {
            when (type) {
                Remote.PING_REQUEST -> sendRaw(Remote.PING_RESPONSE, ProtoWriter().int(1, body.int(1)))
                Remote.PING_RESPONSE -> Unit
                Remote.KEY_INJECT -> {
                    val keyCode = body.int(1)
                    val direction = body.int(2)
                    if (keyCode == 0 || direction == 0) {
                        sendErrorAndClose(TvError.INVALID_ARGUMENT.ordinal)
                        return
                    }
                    handler.onKeyInject(keyCode, direction)
                }
                Remote.MOUSE_EVENT -> handler.onMouseEvent(body.int(1), body.int(2), body.int(3))
                Remote.ADJUST_VOLUME_LEVEL -> handler.onAdjustVolume(body.int(2))
                Remote.SET_VOLUME_LEVEL -> handler.onSetVolume(body.int(2))
                Remote.IME_KEY_INJECT -> handler.onImeKeyInject(body.int(1))
                Remote.IME_BATCH_EDIT -> {
                    val fieldId = body.int(1)
                    val counter = body.int(2)
                    val edits = body.messages(3)
                    handler.onImeBatchEdit(fieldId, counter, edits)
                }
                Remote.APP_LINK -> {
                    val url = body.string(1).orEmpty()
                    val pkg = body.string(2)?.takeIf { it.isNotBlank() }
                    val storeIfMissing = body.bool(3)
                    val ok = handler.onAppLink(url, pkg, storeIfMissing)
                    if (!ok) {
                        sendErrorAndClose(TvError.INVALID_ARGUMENT.ordinal)
                    }
                }
            }
        }

        fun sendRaw(type: Int, payload: ProtoWriter) {
            if (closed) return
            val bytes = ProtoWriter().message(type, payload).toByteArray()
            runCatching {
                writer.execute {
                    if (!closed && !socket.isClosed) {
                        runCatching { output.writeDelimited(bytes) }.onFailure { close() }
                    }
                }
            }
        }

        private fun sendErrorAndClose(code: Int) {
            sendRaw(Remote.ERROR, ProtoWriter().int(1, code))
            runCatching { Thread.sleep(50) }
            close()
        }

        override fun close() {
            closed = true
            runCatching { socket.close() }
            writer.shutdownNow()
        }
    }

    private fun buildVolumeMessage(volume: VolumeInfo): ProtoWriter {
        return ProtoWriter()
            .int(1, 1)
            .int(2, 0)
            .string(3, deviceModel)
            .int(4, 2) // ABSOLUTE
            .int(5, 0)
            .int(6, volume.max.coerceAtLeast(1))
            .int(7, volume.level.coerceIn(0, volume.max.coerceAtLeast(1)))
            .bool(8, volume.muted)
    }

    private fun buildImeFieldMessage(snapshot: ImeSnapshot, counter: Int): ProtoWriter {
        val editor = ProtoWriter()
            .int(1, snapshot.fieldId)
            .int(2, snapshot.inputType)
            .int(3, snapshot.imeOptions)
        snapshot.hint?.let { editor.string(10, it) }
        snapshot.label?.let { editor.string(11, it) }
        snapshot.packageName?.let { editor.string(12, it) }

        val status = ProtoWriter()
            .int(1, counter)
            .string(2, snapshot.text)
            .int(3, snapshot.selectionStart)
            .int(4, snapshot.selectionEnd)

        return ProtoWriter()
            .message(1, editor)
            .message(2, status)
    }

    companion object {
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val IDLE_TIMEOUT_MS = 35_000
        private const val PING_INTERVAL_MS = 10_000L
    }
}
