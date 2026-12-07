package com.felipe.localdrop.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.felipe.localdrop.R
import com.felipe.localdrop.dlna.DlnaRendererServer
import com.felipe.localdrop.media.MediaPlaybackController
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.model.TransferProgress
import com.felipe.localdrop.network.Protocol
import com.felipe.localdrop.storage.ReceivedFilesRepository
import com.felipe.localdrop.ui.IncomingPromptActivity
import com.felipe.localdrop.ui.MainActivity
import com.felipe.localdrop.ui.MediaPlayerActivity
import com.felipe.localdrop.util.DeviceUtils
import com.felipe.localdrop.util.FileOpenHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class TransferForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repository: ReceivedFilesRepository
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var dlnaServer: DlnaRendererServer? = null

    override fun onCreate() {
        super.onCreate()
        repository = ReceivedFilesRepository(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nsdManager = getSystemService(Context.NSD_SERVICE) as? NsdManager
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            DeviceUtils.setStandbyEnabled(this, false)
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_REFRESH_DLNA) {
            syncDlnaState()
            return START_STICKY
        }

        if (intent?.action == ACTION_REFRESH_CONFIG) {
            if (running) {
                registerNsdService()
                dlnaServer?.stop()
                dlnaServer = null
                syncDlnaState()
                notificationManager.notify(STANDBY_NOTIFICATION_ID, buildStandbyNotification())
            }
            return START_STICKY
        }

        val notification = buildStandbyNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                STANDBY_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(STANDBY_NOTIFICATION_ID, notification)
        }

        if (!running) {
            running = true
            TransferEventBus.setServiceRunning(true)
            startTcpServer()
            startUdpResponder()
            registerNsdService()
        }
        syncDlnaState()

        return START_STICKY
    }

    override fun onDestroy() {
        stopServers()
        TransferEventBus.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopSelfCleanly() {
        running = false
        stopServers()
        TransferEventBus.setServiceRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun syncDlnaState() {
        if (DeviceUtils.isDlnaEnabled(this)) {
            if (dlnaServer == null) {
                dlnaServer = DlnaRendererServer(applicationContext).also { it.start() }
            }
        } else {
            dlnaServer?.stop()
            dlnaServer = null
        }
    }

    private fun stopServers() {
        unregisterNsdService()
        dlnaServer?.stop()
        dlnaServer = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        udpSocket = null
    }

    private fun startTcpServer() {
        serviceScope.launch {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Protocol.TCP_PORT))
                }
                serverSocket = server

                while (running && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        handleIncomingTransfer(client)
                    }
                }
            } catch (_: Exception) {
                TransferEventBus.setServiceRunning(false)
            }
        }
    }

    private fun handleIncomingTransfer(socket: Socket) {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalDrop:TransferWake")?.apply {
            setReferenceCounted(false)
            acquire(5 * 60 * 1000L)
        }

        var tempPartFile: java.io.File? = null
        var socketHandedOff = false
        try {
            socket.soTimeout = 30000
            val dataIn = DataInputStream(BufferedInputStream(socket.getInputStream(), Protocol.BUFFER_SIZE))
            val out = BufferedOutputStream(socket.getOutputStream())

            val headerLen = dataIn.readInt()
            if (headerLen <= 0 || headerLen > Protocol.MAX_HEADER_BYTES) {
                out.write("ERR:INVALID_HEADER\n".toByteArray())
                out.flush()
                return
            }

            val headerBytes = ByteArray(headerLen)
            dataIn.readFully(headerBytes)
            val header = JSONObject(String(headerBytes, Charsets.UTF_8))

            val command = header.optString("command", Protocol.CMD_FILE)
            val senderName = header.optString("senderName").ifBlank { "Dispositivo" }

            if (command == Protocol.CMD_PLAY_MEDIA) {
                val mediaUrl = header.optString("mediaUrl").trim()
                val title = header.optString("title").ifBlank { "Mídia de $senderName" }
                val mediaMime = header.optString("mimeType", "video/*").ifBlank { "video/*" }
                if (mediaUrl.isBlank()) {
                    out.write("ERR:EMPTY_URL\n".toByteArray())
                    out.flush()
                    return
                }
                out.write("OK\n".toByteArray())
                out.flush()
                MediaPlaybackController.setPendingMedia(mediaUrl, title, mediaMime, senderName)
                MediaPlayerActivity.launchMedia(this, mediaUrl, title, mediaMime, senderName)
                return
            }

            if (command == Protocol.CMD_MIRROR_START) {
                val w = header.optInt("width", 1280)
                val h = header.optInt("height", 720)
                out.write("OK\n".toByteArray())
                out.flush()
                socket.soTimeout = 0
                socketHandedOff = true
                MediaPlaybackController.setMirrorSession(socket, dataIn, w, h, senderName)
                MediaPlayerActivity.launchMirror(this)
                return
            }

            val fileName = header.optString("fileName").ifBlank { "arquivo_${System.currentTimeMillis()}" }
            val fileSize = header.optLong("fileSize", -1L)
            val mimeType = header.optString("mimeType", "*/*")
            val fileIndex = header.optInt("fileIndex", 1)
            val totalFiles = header.optInt("totalFiles", 1)

            if (fileSize < 0L) {
                out.write("ERR:INVALID_SIZE\n".toByteArray())
                out.flush()
                return
            }

            tempPartFile = repository.createTempPartFile(fileName)
            out.write("OK\n".toByteArray())
            out.flush()

            val buffer = ByteArray(Protocol.BUFFER_SIZE)
            var remaining = fileSize
            var receivedTotal = 0L
            val startTime = System.currentTimeMillis()
            var lastUiUpdate = startTime

            FileOutputStream(tempPartFile).use { fos ->
                BufferedOutputStream(fos, Protocol.BUFFER_SIZE).use { bos ->
                    while (remaining > 0L) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = dataIn.read(buffer, 0, toRead)
                        if (read == -1) {
                            throw IllegalStateException("Conexão encerrada antes do fim do arquivo.")
                        }
                        bos.write(buffer, 0, read)
                        remaining -= read
                        receivedTotal += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate >= 120L || remaining == 0L) {
                            val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                            val speed = (receivedTotal / elapsedSec).toLong()
                            TransferEventBus.updateIncomingProgress(
                                TransferProgress(
                                    isActive = true,
                                    isSending = false,
                                    peerName = senderName,
                                    fileName = fileName,
                                    fileIndex = fileIndex,
                                    totalFiles = totalFiles,
                                    bytesTransferred = receivedTotal,
                                    totalBytes = fileSize,
                                    bytesPerSecond = speed,
                                    statusMessage = "Recebendo de $senderName..."
                                )
                            )
                            lastUiUpdate = now
                        }
                    }
                    bos.flush()
                }
            }

            val savedFile = repository.commitReceivedFile(
                partFile = tempPartFile,
                desiredName = fileName,
                mimeType = mimeType,
                senderName = senderName
            )
            tempPartFile = null

            out.write("DONE\n".toByteArray())
            out.flush()

            TransferEventBus.updateIncomingProgress(null)
            TransferEventBus.emitFileReceived(savedFile)

            if (!TransferEventBus.isUiForeground) {
                val canOverlay = Settings.canDrawOverlays(this)
                val popupEnabled = DeviceUtils.isOverlayPopupEnabled(this)
                if (canOverlay && popupEnabled) {
                    launchIncomingOverlayPrompt(savedFile)
                } else {
                    postFileReceivedNotification(savedFile)
                }
            }
        } catch (_: Exception) {
            tempPartFile?.delete()
            TransferEventBus.updateIncomingProgress(null)
        } finally {
            if (!socketHandedOff) {
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
            try {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun startUdpResponder() {
        serviceScope.launch {
            try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Protocol.UDP_DISCOVERY_PORT))
                }
                udpSocket = socket
                val buf = ByteArray(4096)

                while (running && !socket.isClosed) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break
                    }

                    val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    try {
                        val json = JSONObject(raw)
                        if (json.optString("type") == Protocol.UDP_MSG_DISCOVER) {
                            val senderId = json.optString("deviceId")
                            val myId = DeviceUtils.getDeviceId(this@TransferForegroundService)
                            if (senderId != myId) {
                                val reply = JSONObject().apply {
                                    put("type", Protocol.UDP_MSG_ANNOUNCE)
                                    put("deviceId", myId)
                                    put("deviceName", DeviceUtils.getDeviceName(this@TransferForegroundService))
                                    put("deviceType", DeviceUtils.getDeviceType(this@TransferForegroundService).toWire())
                                    put("port", Protocol.TCP_PORT)
                                }.toString().toByteArray(Charsets.UTF_8)

                                val replyPacket = DatagramPacket(
                                    reply,
                                    reply.size,
                                    packet.socketAddress
                                )
                                socket.send(replyPacket)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun registerNsdService() {
        val manager = nsdManager ?: return
        unregisterNsdService()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "${Protocol.NSD_SERVICE_PREFIX}${DeviceUtils.getDeviceName(this@TransferForegroundService)}"
            serviceType = Protocol.NSD_SERVICE_TYPE
            port = Protocol.TCP_PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            registrationListener = null
        }
    }

    private fun unregisterNsdService() {
        val listener = registrationListener ?: return
        registrationListener = null
        try {
            nsdManager?.unregisterService(listener)
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannels() {
        val standbyChannel = NotificationChannel(
            CHANNEL_STANDBY,
            "Modo de espera em segundo plano",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantém o dispositivo visível na rede local com baixo consumo de energia"
            setShowBadge(false)
        }

        val receivedChannel = NotificationChannel(
            CHANNEL_RECEIVED,
            "Arquivos recebidos",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifica quando um arquivo chega e pergunta o que deseja fazer"
        }

        notificationManager.createNotificationChannel(standbyChannel)
        notificationManager.createNotificationChannel(receivedChannel)
    }

    private fun buildStandbyNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ips = DeviceUtils.getLocalIpAddresses().firstOrNull() ?: "Wi-Fi"
        return NotificationCompat.Builder(this, CHANNEL_STANDBY)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("LocalDrop em espera ($ips)")
            .setContentText("Pronto para receber arquivos e APKs com baixo consumo")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Pausar espera", stopPending)
            .build()
    }

    private fun launchIncomingOverlayPrompt(receivedFile: ReceivedFile) {
        val notifId = receivedFile.filePath.hashCode()
        val overlayIntent = Intent(this, IncomingPromptActivity::class.java).apply {
            putExtra(EXTRA_FILE_PATH, receivedFile.filePath)
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
            putExtra(IncomingPromptActivity.EXTRA_FILE_NAME, receivedFile.fileName)
            putExtra(IncomingPromptActivity.EXTRA_MIME_TYPE, receivedFile.mimeType)
            putExtra(IncomingPromptActivity.EXTRA_SENDER_NAME, receivedFile.senderName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        try {
            startActivity(overlayIntent)
        } catch (_: Exception) {
            postFileReceivedNotification(receivedFile)
        }
    }

    private fun postFileReceivedNotification(receivedFile: ReceivedFile) {
        val notifId = receivedFile.filePath.hashCode()
        val actionLabel = FileOpenHelper.suggestedActionLabel(receivedFile.fileName, receivedFile.mimeType)
        val sizeText = DeviceUtils.formatBytes(receivedFile.fileSize)

        val overlayPending = PendingIntent.getActivity(
            this,
            notifId + 3,
            Intent(this, IncomingPromptActivity::class.java).apply {
                putExtra(EXTRA_FILE_PATH, receivedFile.filePath)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
                putExtra(IncomingPromptActivity.EXTRA_FILE_NAME, receivedFile.fileName)
                putExtra(IncomingPromptActivity.EXTRA_MIME_TYPE, receivedFile.mimeType)
                putExtra(IncomingPromptActivity.EXTRA_SENDER_NAME, receivedFile.senderName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val promptIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_PROMPT_RECEIVED_FILE
            putExtra(EXTRA_FILE_PATH, receivedFile.filePath)
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val promptPending = PendingIntent.getActivity(
            this,
            notifId,
            promptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openDirectIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_RECEIVED_FILE
            putExtra(EXTRA_FILE_PATH, receivedFile.filePath)
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openDirectPending = PendingIntent.getActivity(
            this,
            notifId + 1,
            openDirectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DELETE_FILE
            putExtra(EXTRA_FILE_PATH, receivedFile.filePath)
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
        }
        val deletePending = PendingIntent.getBroadcast(
            this,
            notifId + 2,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_RECEIVED)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Recebido: ${receivedFile.fileName}")
            .setContentText("De ${receivedFile.senderName} ($sizeText) • O que deseja fazer?")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Arquivo recebido de ${receivedFile.senderName} ($sizeText).\nToque para escolher o que fazer ou use as ações abaixo."
                )
            )
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setFullScreenIntent(overlayPending, true)
            .setContentIntent(promptPending)
            .addAction(0, actionLabel, openDirectPending)
            .addAction(0, "Apagar", deletePending)
            .build()

        notificationManager.notify(notifId, notification)
    }

    companion object {
        const val CHANNEL_STANDBY = "localdrop_standby"
        const val CHANNEL_RECEIVED = "localdrop_received"
        const val STANDBY_NOTIFICATION_ID = 1001

        const val ACTION_START = "com.felipe.localdrop.action.START_STANDBY"
        const val ACTION_STOP = "com.felipe.localdrop.action.STOP_STANDBY"
        const val ACTION_REFRESH_DLNA = "com.felipe.localdrop.action.REFRESH_DLNA"
        const val ACTION_REFRESH_CONFIG = "com.felipe.localdrop.action.REFRESH_CONFIG"
        const val ACTION_PROMPT_RECEIVED_FILE = "com.felipe.localdrop.action.PROMPT_RECEIVED"
        const val ACTION_OPEN_RECEIVED_FILE = "com.felipe.localdrop.action.OPEN_RECEIVED"

        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

        fun start(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun refreshDlna(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_REFRESH_DLNA
            }
            context.startService(intent)
        }

        fun refreshConfig(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_REFRESH_CONFIG
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
