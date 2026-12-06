package app.libremotereceiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import app.libremotetvservice.protocol.ProtoMessage
import app.libremotetvservice.protocol.REMOTE_PORT
import app.libremotetvservice.protocol.TvPairingServer
import app.libremotetvservice.protocol.TvRemoteServer

/**
 * Runs the Android TV Remote v2 fallback server (ports 6467 & 6466 + `_androidtvremote2._tcp`)
 * ONLY when Google's native Android TV Remote Service is absent (e.g., AOSP projectors/boxes).
 * On certified Android TVs (like Mi Stick), this service stays inactive so native control is unaffected.
 */
class TvRemoteFallbackService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var pairingServer: TvPairingServer? = null
    private var remoteServer: TvRemoteServer? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    @Volatile private var started = false

    override fun onCreate() {
        super.onCreate()
        current = this
        nsdManager = getSystemService(NsdManager::class.java)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (isNativeRemoteServicePresent(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (!started) {
            started = true
            Thread({ startServers() }, "tv-remote-init").start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        started = false
        if (current === this) current = null
        unregisterMdns()
        runCatching { pairingServer?.close() }
        runCatching { remoteServer?.close() }
        pairingServer = null
        remoteServer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    fun cancelPairing(sessionId: Int) {
        Thread({ pairingServer?.cancelSession(sessionId) }, "tv-pairing-cancel").start()
    }

    fun disconnectClient(pin: String) {
        remoteServer?.disconnectClient(pin)
    }

    fun notifyImeChanged(snapshot: TvRemoteServer.ImeSnapshot) {
        remoteServer?.broadcastImeField(snapshot)
    }

    fun notifyImeTextChanged(text: String, selStart: Int, selEnd: Int, fromPhone: Boolean = true) {
        remoteServer?.broadcastImeText(text, selStart, selEnd, fromPhone = fromPhone)
    }

    private fun startServers() {
        val identity = receiver.identity.get()
        val deviceName = getDeviceName()

        val pairing = TvPairingServer(
            identity = identity,
            deviceName = deviceName,
            handler = object : TvPairingServer.Handler {
                override fun onShowPairingCode(sessionId: Int, clientName: String, code: String) {
                    main.post { PairingPromptActivity.show(this@TvRemoteFallbackService, sessionId, clientName, code) }
                }

                override fun onHidePairingCode(sessionId: Int) {
                    main.post { PairingPromptActivity.dismiss(sessionId) }
                }

                override fun onPaired(clientPin: String, clientName: String) {
                    receiver.remoteClients.addOrUpdate(clientPin, clientName)
                    main.post {
                        Toast.makeText(
                            this@TvRemoteFallbackService,
                            getString(R.string.remote_paired_toast, clientName),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                override fun onFailed(error: Throwable) {
                    Log.i(TAG, "Pairing connection closed: ${error.message}")
                }
            }
        )

        val remote = TvRemoteServer(
            identity = identity,
            isClientPaired = { pin -> receiver.remoteClients.isPaired(pin) },
            deviceModel = Build.MODEL ?: "Android TV",
            deviceManufacturer = Build.MANUFACTURER ?: "Android",
            osVersion = Build.VERSION.RELEASE ?: "13",
            serviceVersion = BuildConfig.VERSION_NAME,
            handler = object : TvRemoteServer.Handler {
                override fun getVolume(): TvRemoteServer.VolumeInfo = readVolume()

                override fun getImeSnapshot(): TvRemoteServer.ImeSnapshot {
                    val ime = RemoteInputMethodService.instance
                    if (ime != null && ime.hasActiveInput()) {
                        return ime.getCurrentSnapshot()
                    }
                    return RemoteAccessibilityService.instance?.getCurrentImeSnapshot()
                        ?: TvRemoteServer.ImeSnapshot(0, 0, 0, null, null, null, "", 0, 0)
                }

                override fun onKeyInject(keyCode: Int, direction: Int) {
                    if ((direction == 3 || direction == 1) && RemoteInputMethodService.instance?.applyKeyCode(keyCode) == true) {
                        return
                    }
                    RemoteAccessibilityService.instance?.handleKeyInject(keyCode, direction)
                        ?: run {
                            // Even without Accessibility, volume & media keys still work natively
                            if (direction == 3 || direction == 1) handleKeyWithoutAccessibility(keyCode)
                        }
                }

                override fun onAdjustVolume(direction: Int) {
                    VolumeControl.adjust(this@TvRemoteFallbackService, direction)
                    remoteServer?.broadcastVolume(readVolume())
                }

                override fun onSetVolume(level: Int) {
                    val audio = getSystemService(AudioManager::class.java) ?: return
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
                    remoteServer?.broadcastVolume(readVolume())
                }

                override fun onImeKeyInject(keyCode: Int) {
                    if (RemoteInputMethodService.instance?.applyKeyCode(keyCode) == true) return
                    RemoteAccessibilityService.instance?.handleKeyInject(keyCode, 3)
                }

                override fun onImeBatchEdit(fieldId: Int, counter: Int, edits: List<ProtoMessage>) {
                    if (RemoteInputMethodService.instance?.applyBatchEdit(fieldId, edits) == true) return
                    RemoteAccessibilityService.instance?.handleImeBatchEdit(fieldId, edits)
                }

                override fun onMouseEvent(action: Int, dx: Int, dy: Int) {
                    RemoteAccessibilityService.instance?.handleMouseEvent(action, dx, dy)
                }

                override fun onAppLink(url: String, packageName: String?, storePageIfMissing: Boolean): Boolean {
                    return openAppLink(url, packageName, storePageIfMissing)
                }

                override fun onFailed(error: Throwable) {
                    Log.i(TAG, "Remote connection ended: ${error.message}")
                }
            }
        )

        val pairingOk = runCatching { pairing.start() }.isSuccess
        val remoteOk = runCatching { remote.start() }.isSuccess
        if (!pairingOk || !remoteOk) {
            // Port is already held (likely by native remote service or another process): back off cleanly.
            runCatching { pairing.close() }
            runCatching { remote.close() }
            main.post { stopSelf() }
            return
        }

        pairingServer = pairing
        remoteServer = remote
        registerMdns(deviceName)
    }

    private fun handleKeyWithoutAccessibility(keyCode: Int) {
        when (keyCode) {
            24 -> VolumeControl.adjust(this, VolumeControl.DIR_RAISE)
            25 -> VolumeControl.adjust(this, VolumeControl.DIR_LOWER)
            164 -> VolumeControl.adjust(this, VolumeControl.DIR_TOGGLE_MUTE)
        }
    }

    private fun openAppLink(url: String, packageName: String?, storePageIfMissing: Boolean): Boolean {
        if (url.isBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (url.startsWith("libremote://")) {
                setPackage(this@TvRemoteFallbackService.packageName)
            } else if (!packageName.isNullOrBlank()) {
                setPackage(packageName)
            }
        }
        if (intent.resolveActivity(packageManager) != null) {
            return runCatching { startActivity(intent) }.isSuccess
        }
        if (!packageName.isNullOrBlank()) {
            val launch = packageManager.getLeanbackLaunchIntentForPackage(packageName)
                ?: packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return runCatching { startActivity(launch) }.isSuccess
            }
        }
        if (storePageIfMissing && !packageName.isNullOrBlank()) {
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (market.resolveActivity(packageManager) != null) {
                return runCatching { startActivity(market) }.isSuccess
            }
        }
        return false
    }

    private fun readVolume(): TvRemoteServer.VolumeInfo {
        val audio = getSystemService(AudioManager::class.java)
        val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val level = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        val muted = audio?.isStreamMute(AudioManager.STREAM_MUSIC) ?: false
        return TvRemoteServer.VolumeInfo(level, max, muted)
    }

    private fun registerMdns(serviceName: String) {
        val manager = nsdManager ?: return
        unregisterMdns()
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = MDNS_TYPE
            this.port = REMOTE_PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        nsdListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { nsdListener = null }
    }

    private fun unregisterMdns() {
        val listener = nsdListener ?: return
        nsdListener = null
        runCatching { nsdManager?.unregisterService(listener) }
    }

    private fun getDeviceName(): String {
        val globalName = runCatching { Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        return globalName?.takeIf { it.isNotBlank() } ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.remote_service_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, ReceiveActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            this,
            200,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_smartphone)
            .setContentTitle(getString(R.string.remote_service_notif_title))
            .setContentText(getString(R.string.remote_service_notif_text))
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    companion object {
        private const val TAG = "TvRemoteFallback"
        private const val MDNS_TYPE = "_androidtvremote2._tcp."
        private const val CHANNEL_ID = "libremote_fallback_service"
        private const val NOTIF_ID = 6466
        private const val GOOGLE_TV_REMOTE_PKG = "com.google.android.tv.remote.service"

        @Volatile
        var current: TvRemoteFallbackService? = null
            private set

        fun isNativeRemoteServicePresent(context: Context): Boolean {
            return runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    context.packageManager.getPackageInfo(
                        GOOGLE_TV_REMOTE_PKG,
                        PackageManager.PackageInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(GOOGLE_TV_REMOTE_PKG, 0)
                }
                true
            }.getOrDefault(false)
        }

        fun ensureStartedIfNeeded(context: Context) {
            if (isNativeRemoteServicePresent(context)) return
            val intent = Intent(context, TvRemoteFallbackService::class.java)
            runCatching { context.startForegroundService(intent) }
        }
    }
}
