package com.imerologiomorou.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LocalSyncManager(
    private val context: Context,
    private val onStateChanged: (JSONObject) -> Unit,
    private val onRemoteSnapshotReceived: (json: String, peerLabel: String, initiatedByUs: Boolean) -> Unit,
    private val onSyncFinished: (ok: Boolean, errorCode: String, syncedCount: Int, manual: Boolean) -> Unit
) {

    companion object {
        const val DEFAULT_TCP_PORT = 47821
        const val UDP_DISCOVERY_PORT = 47822
        const val SERVICE_TYPE = "_imerologiomorou._tcp."
        private const val PREFS_NAME = "imerologio_wifi_sync_prefs"
        private const val KEY_DEVICE_ID = "device_id"
        private const val FRAME_MAGIC = 0x494D5359 // "IMSY"
        private const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024
        private const val PEER_STALE_MS = 45_000L
    }

    data class PeerInfo(
        val id: String,
        val host: String,
        val port: Int,
        val name: String,
        val lastSeenMs: Long
    )

    private val appContext = context.applicationContext
    private val deviceId: String = loadOrCreateDeviceId()
    private val deviceLabel: String = buildDeviceLabel()

    private val running = AtomicBoolean(false)
    private val syncing = AtomicBoolean(false)
    private val nsdResolving = AtomicBoolean(false)

    @Volatile
    private var latestLocalSnapshot: String = "{}"

    @Volatile
    private var tcpPort: Int = DEFAULT_TCP_PORT

    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null

    private val peers = ConcurrentHashMap<String, PeerInfo>()
    private val ioExecutor = Executors.newCachedThreadPool()

    private fun loadOrCreateDeviceId(): String {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(10)
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    private fun buildDeviceLabel(): String {
        val raw = (Build.MODEL ?: "Android").replace("|", " ").trim()
        return if (raw.isNotEmpty()) raw.take(28) else "Android"
    }

    fun updateLocalSnapshot(snapshotJson: String) {
        if (snapshotJson.isNotBlank()) {
            latestLocalSnapshot = snapshotJson
        }
    }

    fun isRunning(): Boolean = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) {
            emitStatus()
            return
        }
        acquireMulticastLock()
        startTcpServer()
        startUdpDiscovery()
        startNsd()
        emitStatus()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) {
            return
        }
        stopNsd()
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

        releaseMulticastLock()
        peers.clear()
        emitStatus()
    }

    fun triggerDiscoveryPing() {
        if (!running.get()) return
        ioExecutor.execute {
            sendUdpBroadcastPing()
            pruneStalePeers()
            emitStatus()
        }
    }

    fun getStatusJson(): JSONObject {
        pruneStalePeers()
        val ip = getLocalWifiIpv4()
        val displayAddr = if (ip.isNotEmpty()) {
            if (tcpPort == DEFAULT_TCP_PORT) ip else "$ip:$tcpPort"
        } else {
            ""
        }
        val peerArray = JSONArray()
        for (p in peers.values) {
            peerArray.put(JSONObject().apply {
                put("id", p.id)
                put("host", p.host)
                put("port", p.port)
                put("name", p.name)
            })
        }
        return JSONObject().apply {
            put("running", running.get())
            put("localIp", ip)
            put("localAddress", displayAddr)
            put("port", tcpPort)
            put("deviceName", deviceLabel)
            put("peers", peerArray)
        }
    }

    private fun emitStatus() {
        try {
            onStateChanged(getStatusJson())
        } catch (_: Exception) {
        }
    }

    private fun acquireMulticastLock() {
        try {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val lock = wm.createMulticastLock("ImerologioMorouSyncLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            multicastLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    private fun getLocalWifiIpv4(): String {
        try {
            var fallback = ""
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return ""
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = (iface.name ?: "").lowercase()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap")) {
                            return host
                        }
                        if (fallback.isEmpty() && addr.isSiteLocalAddress) {
                            fallback = host
                        }
                    }
                }
            }
            return fallback
        } catch (_: Exception) {
            return ""
        }
    }

    private fun startTcpServer() {
        ioExecutor.execute {
            try {
                val srv = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(DEFAULT_TCP_PORT))
                    }
                } catch (_: Exception) {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(0))
                    }
                }
                serverSocket = srv
                tcpPort = srv.localPort
                emitStatus()

                while (running.get() && !srv.isClosed) {
                    val client = try {
                        srv.accept()
                    } catch (_: Exception) {
                        break
                    }
                    handleIncomingClient(client)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleIncomingClient(socket: Socket) {
        ioExecutor.execute {
            try {
                socket.soTimeout = 10_000
                socket.use { s ->
                    val input = DataInputStream(s.getInputStream())
                    val output = DataOutputStream(s.getOutputStream())
                    val remoteJson = readFrame(input)
                    writeFrame(output, latestLocalSnapshot)
                    val peerHost = s.inetAddress?.hostAddress ?: "Wi-Fi"
                    val parsedLabel = extractDeviceLabel(remoteJson, peerHost)
                    onRemoteSnapshotReceived(remoteJson, parsedLabel, false)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun extractDeviceLabel(json: String, fallback: String): String {
        return try {
            val obj = JSONObject(json)
            val lbl = obj.optString("deviceName", "").trim()
            if (lbl.isNotEmpty()) lbl else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    private fun startUdpDiscovery() {
        ioExecutor.execute {
            try {
                val ds = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 2500
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                udpSocket = ds

                val buf = ByteArray(512)
                var lastPingSent = 0L

                while (running.get() && !ds.isClosed) {
                    val now = System.currentTimeMillis()
                    if (now - lastPingSent >= 5000L) {
                        lastPingSent = now
                        sendUdpBroadcastPing()
                        pruneStalePeers()
                        emitStatus()
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        ds.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val senderHost = packet.address?.hostAddress ?: continue
                        handleUdpPacket(msg, senderHost, packet.port)
                    } catch (_: Exception) {
                        // Receive timeout is expected so we can send periodic pings
                    }
                }
            } catch (_: Exception) {
                // Fallback periodic sender if port 47822 couldn't be bound
                while (running.get()) {
                    sendUdpBroadcastPing()
                    try {
                        Thread.sleep(6000L)
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }
    }

    private fun handleUdpPacket(msg: String, senderHost: String, senderPort: Int) {
        val parts = msg.split("|")
        if (parts.size < 3) return
        val kind = parts[0]
        val remoteId = parts[1].trim()
        val remoteTcpPort = parts[2].trim().toIntOrNull() ?: return
        val remoteName = if (parts.size >= 4 && parts[3].isNotBlank()) parts[3].trim() else senderHost

        if (remoteId.isEmpty() || remoteId == deviceId || remoteTcpPort !in 1..65535) return

        val isNew = !peers.containsKey(remoteId)
        peers[remoteId] = PeerInfo(
            id = remoteId,
            host = senderHost,
            port = remoteTcpPort,
            name = remoteName,
            lastSeenMs = System.currentTimeMillis()
        )
        if (isNew) {
            emitStatus()
        }

        if (kind == "IMEROLOGIO_PING") {
            val pong = "IMEROLOGIO_PONG|$deviceId|$tcpPort|$deviceLabel".toByteArray(Charsets.UTF_8)
            try {
                val targetAddr = InetAddress.getByName(senderHost)
                val reply = DatagramPacket(pong, pong.size, targetAddr, senderPort)
                udpSocket?.send(reply)
            } catch (_: Exception) {
            }
        }
    }

    private fun sendUdpBroadcastPing() {
        val payload = "IMEROLOGIO_PING|$deviceId|$tcpPort|$deviceLabel".toByteArray(Charsets.UTF_8)
        val targets = LinkedHashSet<InetAddress>()
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            if (ifaces != null) {
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    for (ia in iface.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast != null) targets.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {
        }

        for (target in targets) {
            try {
                val sock = udpSocket
                val pkt = DatagramPacket(payload, payload.size, target, UDP_DISCOVERY_PORT)
                if (sock != null && !sock.isClosed) {
                    sock.send(pkt)
                } else {
                    DatagramSocket().use { tmp ->
                        tmp.broadcast = true
                        tmp.send(pkt)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun startNsd() {
        try {
            val mgr = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr

            val serviceName = "BabyDiary_${deviceId.take(6)}"
            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = SERVICE_TYPE
                this.port = tcpPort
            }

            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    registeredServiceName = info.serviceName
                }

                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            registrationListener = regListener
            mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)

            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (!running.get()) return
                    if (service.serviceType != SERVICE_TYPE) return
                    val foundName = service.serviceName ?: return
                    if (foundName == registeredServiceName || foundName == serviceName) return
                    resolveNsdService(mgr, service)
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    val lostName = service.serviceName ?: return
                    if (peers.remove(lostName) != null) {
                        emitStatus()
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    try {
                        mgr.stopServiceDiscovery(this)
                    } catch (_: Exception) {
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            discoveryListener = discListener
            mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(mgr: NsdManager, service: NsdServiceInfo) {
        if (!nsdResolving.compareAndSet(false, true)) return
        try {
            mgr.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    nsdResolving.set(false)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    nsdResolving.set(false)
                    val host = serviceInfo.host?.hostAddress ?: return
                    val port = serviceInfo.port
                    val name = serviceInfo.serviceName ?: host
                    val localIp = getLocalWifiIpv4()
                    if (host == localIp && port == tcpPort) return
                    peers[name] = PeerInfo(
                        id = name,
                        host = host,
                        port = port,
                        name = name,
                        lastSeenMs = System.currentTimeMillis()
                    )
                    emitStatus()
                }
            })
        } catch (_: Exception) {
            nsdResolving.set(false)
        }
    }

    private fun stopNsd() {
        val mgr = nsdManager ?: return
        try {
            discoveryListener?.let { mgr.stopServiceDiscovery(it) }
        } catch (_: Exception) {
        }
        try {
            registrationListener?.let { mgr.unregisterService(it) }
        } catch (_: Exception) {
        }
        discoveryListener = null
        registrationListener = null
        nsdManager = null
    }

    private fun pruneStalePeers() {
        val cutoff = System.currentTimeMillis() - PEER_STALE_MS
        val iter = peers.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.lastSeenMs < cutoff) {
                iter.remove()
            }
        }
    }

    private fun parseManualHostPort(raw: String): Pair<String, Int>? {
        val clean = raw.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        if (clean.isEmpty()) return null
        val colonIdx = clean.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = clean.substring(0, colonIdx).trim()
            val port = clean.substring(colonIdx + 1).trim().toIntOrNull() ?: DEFAULT_TCP_PORT
            if (host.isNotEmpty() && port in 1..65535) Pair(host, port) else null
        } else {
            Pair(clean, DEFAULT_TCP_PORT)
        }
    }

    fun syncNow(snapshotJson: String, manualAddress: String, manualTrigger: Boolean) {
        updateLocalSnapshot(snapshotJson)
        if (!syncing.compareAndSet(false, true)) return

        ioExecutor.execute {
            try {
                if (getLocalWifiIpv4().isEmpty()) {
                    onSyncFinished(false, "no_wifi", 0, manualTrigger)
                    return@execute
                }

                val targets = LinkedHashMap<String, Pair<String, Int>>()
                val manualTarget = parseManualHostPort(manualAddress)
                if (manualTarget != null) {
                    targets["${manualTarget.first}:${manualTarget.second}"] = manualTarget
                } else {
                    pruneStalePeers()
                    if (peers.isEmpty()) {
                        sendUdpBroadcastPing()
                        try {
                            Thread.sleep(900L)
                        } catch (_: Exception) {
                        }
                        pruneStalePeers()
                    }
                    for (p in peers.values) {
                        targets["${p.host}:${p.port}"] = Pair(p.host, p.port)
                    }
                }

                if (targets.isEmpty()) {
                    onSyncFinished(false, "no_peer", 0, manualTrigger)
                    return@execute
                }

                var successCount = 0
                for ((_, hp) in targets) {
                    val ok = exchangeWithHost(hp.first, hp.second, snapshotJson)
                    if (ok) successCount++
                }

                if (successCount > 0) {
                    onSyncFinished(true, "", successCount, manualTrigger)
                } else {
                    onSyncFinished(false, "connect_failed", 0, manualTrigger)
                }
            } finally {
                syncing.set(false)
            }
        }
    }

    private fun exchangeWithHost(host: String, port: Int, outgoingJson: String): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 4500)
                socket.soTimeout = 10_000
                val output = DataOutputStream(socket.getOutputStream())
                val input = DataInputStream(socket.getInputStream())
                writeFrame(output, outgoingJson)
                val remoteJson = readFrame(input)
                val label = extractDeviceLabel(remoteJson, host)
                onRemoteSnapshotReceived(remoteJson, label, true)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun writeFrame(output: DataOutputStream, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        output.writeInt(FRAME_MAGIC)
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    private fun readFrame(input: DataInputStream): String {
        val magic = input.readInt()
        if (magic != FRAME_MAGIC) throw IllegalStateException("Invalid sync header")
        val len = input.readInt()
        if (len < 0 || len > MAX_PAYLOAD_BYTES) throw IllegalStateException("Invalid payload length")
        val buf = ByteArray(len)
        input.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }
}
