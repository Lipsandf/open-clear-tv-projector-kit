package com.felipe.localdrop.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.felipe.localdrop.R
import com.felipe.localdrop.model.PeerDevice
import com.felipe.localdrop.network.Protocol
import com.felipe.localdrop.ui.MainActivity
import com.felipe.localdrop.util.DeviceUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Phone-side foreground `mediaProjection` service that captures the screen using hardware H.264
 * encoding and streams framed NAL units directly to the receiver's [TransferForegroundService].
 */
class ScreenMirrorService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var encoder: MediaCodec? = null
    private var socket: Socket? = null
    private var workerThread: Thread? = null

    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCleanly()
            return START_NOT_STICKY
        }

        val targetHost = intent?.getStringExtra(EXTRA_HOST).orEmpty()
        val targetPort = intent?.getIntExtra(EXTRA_PORT, Protocol.TCP_PORT) ?: Protocol.TCP_PORT
        val targetName = intent?.getStringExtra(EXTRA_PEER_NAME).orEmpty().ifBlank { targetHost }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (targetHost.isBlank() || dataIntent == null || resultCode != Activity.RESULT_OK) {
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        val notif = buildNotification(targetName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        startStreaming(resultCode, dataIntent, targetHost, targetPort, targetName)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCleanly()
        super.onDestroy()
    }

    private fun startStreaming(resultCode: Int, data: Intent, host: String, port: Int, targetName: String) {
        stopResourcesOnly()
        running = true
        _mirroringPeerName.value = targetName

        val metrics = resources.displayMetrics
        val (width, height) = computeVideoDimensions(metrics.widthPixels, metrics.heightPixels)
        val dpi = metrics.densityDpi

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(resultCode, data) ?: run {
            stopCleanly()
            return
        }
        projection = proj

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stopCleanly()
            }
        }
        proj.registerCallback(callback, null)

        workerThread = thread(name = "localdrop-mirror-tx") {
            var codec: MediaCodec? = null
            var display: VirtualDisplay? = null
            var sock: Socket? = null
            try {
                sock = Socket().apply {
                    connect(InetSocketAddress(host, port), 8000)
                    soTimeout = 15_000
                    tcpNoDelay = true
                }
                socket = sock

                val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 65536))
                val sockIn = sock.getInputStream()

                val header = JSONObject().apply {
                    put("command", Protocol.CMD_MIRROR_START)
                    put("senderId", DeviceUtils.getDeviceId(this@ScreenMirrorService))
                    put("senderName", DeviceUtils.getDeviceName(this@ScreenMirrorService))
                    put("width", width)
                    put("height", height)
                }.toString().toByteArray(Charsets.UTF_8)

                out.writeInt(header.size)
                out.write(header)
                out.flush()

                val ackLine = readLineAscii(sockIn)
                if (!ackLine.startsWith("OK")) {
                    throw IllegalStateException("Receiver refused mirror: $ackLine")
                }

                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }

                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
                encoder = codec
                val inputSurface = codec.createInputSurface()
                codec.start()

                display = proj.createVirtualDisplay(
                    "LocalDropMirror",
                    width,
                    height,
                    dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    inputSurface,
                    null,
                    null
                )
                virtualDisplay = display

                val info = MediaCodec.BufferInfo()
                while (running) {
                    val idx = codec.dequeueOutputBuffer(info, 20_000)
                    if (idx >= 0) {
                        val buf = codec.getOutputBuffer(idx)
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            buf.get(chunk)

                            val flagByte = when {
                                (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 -> 1
                                (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 -> 2
                                else -> 0
                            }
                            out.writeInt(chunk.size)
                            out.writeByte(flagByte)
                            out.write(chunk)
                            if (flagByte != 0) out.flush()
                        }
                        codec.releaseOutputBuffer(idx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            } catch (_: Exception) {
            } finally {
                running = false
                runCatching { display?.release() }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { sock?.close() }
                stopCleanly()
            }
        }
    }

    private fun computeVideoDimensions(screenW: Int, screenH: Int): Pair<Int, Int> {
        val safeW = screenW.coerceAtLeast(360)
        val safeH = screenH.coerceAtLeast(360)
        val maxSide = 1280f
        val scale = minOf(maxSide / maxOf(safeW, safeH), 1f)
        val w = (((safeW * scale).toInt() + 8) / 16) * 16
        val h = (((safeH * scale).toInt() + 8) / 16) * 16
        return w.coerceAtLeast(320) to h.coerceAtLeast(320)
    }

    private fun readLineAscii(input: java.io.InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 1024) break
        }
        return sb.toString()
    }

    private fun stopResourcesOnly() {
        running = false
        runCatching { socket?.close() }
        socket = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        encoder = null
        runCatching { projection?.stop() }
        projection = null
    }

    private fun stopCleanly() {
        stopResourcesOnly()
        _mirroringPeerName.value = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Espelhamento de tela",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(peerName: String): Notification {
        val openPending = PendingIntent.getActivity(
            this,
            201,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this,
            202,
            Intent(this, ScreenMirrorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Espelhando tela para $peerName")
            .setContentText("Toque para gerenciar ou encerrar o espelhamento")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "Parar espelhamento", stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "localdrop_mirror"
        private const val NOTIF_ID = 1002
        private const val ACTION_STOP = "com.felipe.localdrop.action.STOP_MIRROR"
        private const val EXTRA_HOST = "extra_host"
        private const val EXTRA_PORT = "extra_port"
        private const val EXTRA_PEER_NAME = "extra_peer_name"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        private val _mirroringPeerName = MutableStateFlow<String?>(null)
        val mirroringPeerName: StateFlow<String?> = _mirroringPeerName.asStateFlow()

        fun start(context: Context, peer: PeerDevice, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenMirrorService::class.java).apply {
                putExtra(EXTRA_HOST, peer.host)
                putExtra(EXTRA_PORT, peer.port)
                putExtra(EXTRA_PEER_NAME, peer.name)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenMirrorService::class.java).apply {
                action = ACTION_STOP
            })
        }
    }
}
