package com.felipe.localdrop.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.felipe.localdrop.model.DeviceType
import com.felipe.localdrop.model.PeerDevice
import com.felipe.localdrop.util.DeviceUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

class DiscoveryManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val peersMap = ConcurrentHashMap<String, PeerDevice>()
    private val _peers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val peers: StateFlow<List<PeerDevice>> = _peers.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var discoveryJob: Job? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val ownDeviceId: String by lazy { DeviceUtils.getDeviceId(context) }

    init {
        loadSavedManualPeers()
    }

    fun startScanning() {
        if (_isScanning.value) return
        _isScanning.value = true

        acquireMulticastLock()
        startNsdDiscovery()

        discoveryJob = scope.launch {
            val socket = try {
                DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 1000
                }
            } catch (_: Exception) {
                null
            }

            if (socket == null) return@launch

            val listenJob = launch {
                val buf = ByteArray(4096)
                while (isActive && !socket.isClosed) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        handleAnnounceJson(text, packet.address?.hostAddress)
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {
                        if (socket.isClosed) break
                    }
                }
            }

            try {
                while (isActive) {
                    sendDiscoveryProbes(socket)
                    pruneStalePeers()
                    delay(2500L)
                }
            } finally {
                listenJob.cancel()
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stopScanning() {
        _isScanning.value = false
        discoveryJob?.cancel()
        discoveryJob = null
        stopNsdDiscovery()
        releaseMulticastLock()
    }

    fun refreshNow() {
        scope.launch {
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 1200
                    sendDiscoveryProbes(socket)
                    val endAt = System.currentTimeMillis() + 1200L
                    val buf = ByteArray(4096)
                    while (System.currentTimeMillis() < endAt) {
                        try {
                            val packet = DatagramPacket(buf, buf.size)
                            socket.receive(packet)
                            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                            handleAnnounceJson(text, packet.address?.hostAddress)
                        } catch (_: SocketTimeoutException) {
                            break
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun addManualPeer(ip: String, customName: String = "", port: Int = Protocol.TCP_PORT) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) return

        val key = "manual:$cleanIp"
        val label = customName.trim().ifEmpty { "Dispositivo ($cleanIp)" }
        peersMap.entries.removeIf { !it.value.isManual && it.value.host == cleanIp }
        val peer = PeerDevice(
            id = key,
            name = label,
            host = cleanIp,
            port = port,
            deviceType = DeviceType.TV,
            isManual = true,
            lastSeenMs = System.currentTimeMillis(),
            isReachable = true
        )
        peersMap[key] = peer
        saveManualPeers()
        publishPeers()

        // Also send a direct unicast probe to fetch its real name & type if online
        scope.launch {
            probeSingleHost(cleanIp)
        }
    }

    fun removeManualPeer(peer: PeerDevice) {
        if (!peer.isManual) return
        peersMap.remove(peer.id)
        saveManualPeers()
        publishPeers()
    }

    private suspend fun probeSingleHost(host: String) {
        try {
            val payload = buildDiscoverPacketBytes()
            DatagramSocket().use { socket ->
                socket.soTimeout = 1500
                val addr = InetAddress.getByName(host)
                socket.send(DatagramPacket(payload, payload.size, addr, Protocol.UDP_DISCOVERY_PORT))
                val buf = ByteArray(4096)
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                handleAnnounceJson(text, packet.address?.hostAddress)
            }
        } catch (_: Exception) {
        }
    }

    private fun sendDiscoveryProbes(socket: DatagramSocket) {
        val payload = buildDiscoverPacketBytes()
        val targets = linkedSetOf<String>()
        targets.addAll(DeviceUtils.getBroadcastAddresses())
        peersMap.values.filter { it.isManual }.forEach { targets.add(it.host) }

        for (target in targets) {
            try {
                val addr = InetAddress.getByName(target)
                socket.send(DatagramPacket(payload, payload.size, addr, Protocol.UDP_DISCOVERY_PORT))
            } catch (_: Exception) {
            }
        }
    }

    private fun buildDiscoverPacketBytes(): ByteArray {
        val json = JSONObject().apply {
            put("type", Protocol.UDP_MSG_DISCOVER)
            put("deviceId", ownDeviceId)
            put("deviceName", DeviceUtils.getDeviceName(context))
            put("deviceType", DeviceUtils.getDeviceType(context).toWire())
            put("port", Protocol.TCP_PORT)
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    private fun handleAnnounceJson(raw: String, sourceHost: String?) {
        try {
            val json = JSONObject(raw)
            val msgType = json.optString("type")
            if (msgType != Protocol.UDP_MSG_ANNOUNCE && msgType != Protocol.UDP_MSG_DISCOVER) return

            val peerId = json.optString("deviceId")
            if (peerId.isBlank() || peerId == ownDeviceId) return

            val host = sourceHost?.takeIf { it.isNotBlank() } ?: return
            val name = json.optString("deviceName").ifBlank { "Android ($host)" }
            val port = json.optInt("port", Protocol.TCP_PORT)
            val deviceType = DeviceType.fromWire(json.optString("deviceType"))

            // If user added this IP manually, update its displayed name & device type while keeping manual flag
            val manualKey = "manual:$host"
            val existingManual = peersMap[manualKey]
            // Drop NSD placeholder or old entries for the same IP / peerId so a device never renders twice.
            peersMap.remove("nsd:$host")
            peersMap.entries.removeIf { entry ->
                !entry.value.isManual && entry.key != peerId && entry.value.host == host
            }
            if (existingManual != null) {
                peersMap[manualKey] = existingManual.copy(
                    name = name,
                    port = port,
                    deviceType = deviceType,
                    lastSeenMs = System.currentTimeMillis(),
                    isReachable = true
                )
                saveManualPeers()
            } else {
                peersMap[peerId] = PeerDevice(
                    id = peerId,
                    name = name,
                    host = host,
                    port = port,
                    deviceType = deviceType,
                    isManual = false,
                    lastSeenMs = System.currentTimeMillis(),
                    isReachable = true
                )
            }
            publishPeers()
        } catch (_: Exception) {
        }
    }

    private fun startNsdDiscovery() {
        val manager = nsdManager ?: return
        stopNsdDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopNsdDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopNsdDiscovery()
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_localdrop")) return
                resolveNsdService(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(Protocol.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            discoveryListener = null
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(serviceInfo: NsdServiceInfo) {
        val manager = nsdManager ?: return
        try {
            manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val hostAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                            ?: resolved.host?.hostAddress
                    } else {
                        resolved.host?.hostAddress
                    } ?: return

                    if (DeviceUtils.getLocalIpAddresses().contains(hostAddr)) return
                    val cleanName = resolved.serviceName.removePrefix(Protocol.NSD_SERVICE_PREFIX)
                    val peerId = "nsd:$hostAddr"
                    val manualKey = "manual:$hostAddr"
                    if (peersMap.containsKey(manualKey)) return
                    if (peersMap.values.none { it.host == hostAddr }) {
                        peersMap[peerId] = PeerDevice(
                            id = peerId,
                            name = cleanName.ifBlank { "Dispositivo ($hostAddr)" },
                            host = hostAddr,
                            port = resolved.port.takeIf { it > 0 } ?: Protocol.TCP_PORT,
                            deviceType = if (cleanName.contains("TV", ignoreCase = true)) DeviceType.TV else DeviceType.PHONE,
                            isManual = false,
                            lastSeenMs = System.currentTimeMillis(),
                            isReachable = true
                        )
                        publishPeers()
                    }
                    scope.launch { probeSingleHost(hostAddr) }
                }
            })
        } catch (_: Exception) {
        }
    }

    private fun stopNsdDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        try {
            nsdManager?.stopServiceDiscovery(listener)
        } catch (_: Exception) {
        }
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        var changed = false
        val iterator = peersMap.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.value.isManual && now - entry.value.lastSeenMs > 15_000L) {
                iterator.remove()
                changed = true
            }
        }
        if (changed) {
            publishPeers()
        }
    }

    private fun publishPeers() {
        val deduped = peersMap.values
            .groupBy { it.host }
            .values
            .map { candidates ->
                candidates.maxWithOrNull(
                    compareBy<PeerDevice> { it.isManual }
                        .thenBy { !it.id.startsWith("nsd:") }
                        .thenBy { it.lastSeenMs }
                )!!
            }
            .sortedWith(compareByDescending<PeerDevice> { !it.isManual }.thenBy { it.name.lowercase() })
        _peers.value = deduped
    }

    private fun loadSavedManualPeers() {
        try {
            val array = JSONArray(DeviceUtils.getManualPeersJson(context))
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val host = obj.optString("host")
                if (host.isBlank()) continue
                val key = "manual:$host"
                peersMap[key] = PeerDevice(
                    id = key,
                    name = obj.optString("name", "Dispositivo ($host)"),
                    host = host,
                    port = obj.optInt("port", Protocol.TCP_PORT),
                    deviceType = DeviceType.fromWire(obj.optString("deviceType")),
                    isManual = true,
                    lastSeenMs = 0L,
                    isReachable = true
                )
            }
            publishPeers()
        } catch (_: Exception) {
        }
    }

    private fun saveManualPeers() {
        try {
            val array = JSONArray()
            peersMap.values.filter { it.isManual }.forEach { peer ->
                array.put(
                    JSONObject().apply {
                        put("name", peer.name)
                        put("host", peer.host)
                        put("port", peer.port)
                        put("deviceType", peer.deviceType.toWire())
                    }
                )
            }
            DeviceUtils.setManualPeersJson(context, array.toString())
        } catch (_: Exception) {
        }
    }

    private fun acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("LocalDropDiscovery")?.apply {
                    setReferenceCounted(false)
                }
            }
            multicastLock?.acquire()
        } catch (_: Exception) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {
        }
    }
}
