package com.example.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.AvatarPresets
import com.example.model.PulseProfile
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.ref.WeakReference
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class ShortRangeStatus(
    val isScanning: Boolean = false,
    val isGhostMode: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiNsdActive: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val nfcSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val missingPermissions: List<String> = emptyList(),
) {
    val radiosReady: Boolean
        get() = wifiEnabled && missingPermissions.isEmpty()
}

/**
 * Offline short-range peer transport combining:
 * 1) Wi-Fi NSD (_nima._tcp) + LAN/Hotspot UDP Broadcast (45454) + TCP socket exchange
 * 2) Wi-Fi Direct DNS-SD local service & discovery (works without any Wi-Fi router)
 * 3) NFC HCE / ISO-DEP tap exchange (optional hardware)
 *
 * Zero Bluetooth usage.
 * Zero nearby-permission, Wi-Fi Direct, or NSD calls when Discovery & Ghost Mode are OFF
 * or after the app is cleared from Recent Apps.
 */
class ShortRangeTransportManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdResolveMutex = Mutex()

    private val _status = MutableStateFlow(ShortRangeStatus())
    val status: StateFlow<ShortRangeStatus> = _status.asStateFlow()

    @Volatile
    private var myProfile: PulseProfile? = null

    @Volatile
    private var ghostModeEnabled: Boolean = false

    @Volatile
    private var lastVisibleState: Boolean = false

    @Volatile
    private var packetListener: ((JSONObject, String) -> Unit)? = null

    private val peerTcpEndpoints = ConcurrentHashMap<String, Pair<InetAddress, Int>>()
    private val peersWithPhoto = ConcurrentHashMap.newKeySet<String>()
    private val lastPullRequestMs = ConcurrentHashMap<String, Long>()
    private val lastFullReplyMs = ConcurrentHashMap<String, Long>()
    private val nsdResolveInFlight = ConcurrentHashMap.newKeySet<String>()

    // Wi-Fi NSD, UDP & TCP
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var serverSocket: ServerSocket? = null
    private var tcpAcceptJob: Job? = null
    private var udpSocket: DatagramSocket? = null
    private var udpReceiveJob: Job? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var localTcpPort: Int = 0
    private var registeredServiceName: String? = null

    // Wi-Fi Direct DNS-SD
    private val wifiP2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var wifiP2pChannel: WifiP2pManager.Channel? = null
    private var wifiP2pReceiver: BroadcastReceiver? = null
    private var wifiP2pJob: Job? = null

    private var syncLoopJob: Job? = null

    init {
        activeInstances.add(WeakReference(this))
        refreshRadioAvailability()
    }

    fun setPacketListener(listener: (JSONObject, String) -> Unit) {
        packetListener = listener
    }

    fun updateMyProfile(profile: PulseProfile?, ghostMode: Boolean = ghostModeEnabled) {
        val prevAvatar = myProfile?.avatarBase64
        myProfile = profile
        ghostModeEnabled = ghostMode
        val shouldBeVisible = profile?.discoverable == true && !ghostMode

        if (profile != null) {
            NimaNfcPayloadStore.updateProfilePayload(
                context = appContext,
                userId = profile.userId,
                nickname = profile.nickname,
                age = profile.age,
                gender = profile.gender,
                vibeZone = profile.vibeZone,
                discoverable = shouldBeVisible,
                hiddenFromUids = profile.hiddenFromUids,
            )
        }

        val shouldScan = shouldBeVisible || (profile != null && ghostMode)
        if (shouldScan && profile != null) {
            lastVisibleState = shouldBeVisible
            start(profile, ghostMode)
            if (shouldBeVisible && prevAvatar != profile.avatarBase64) {
                scope.launch { broadcastProfileToKnownPeers(profile) }
            }
        } else {
            val wasVisible = lastVisibleState
            lastVisibleState = false
            stop()
            if (profile != null && wasVisible) {
                scope.launch { broadcastProfileToKnownPeers(profile) }
            }
        }
    }

    fun updateGhostMode(ghostMode: Boolean) {
        ghostModeEnabled = ghostMode
        updateMyProfile(myProfile, ghostMode)
    }

    fun refreshRadioAvailability(): ShortRangeStatus {
        val nfcAdapter = try {
            NfcAdapter.getDefaultAdapter(appContext)
        } catch (_: Exception) {
            null
        }
        val wifiOn = try {
            wifiManager?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }
        val missing = missingShortRangePermissions(appContext)
        val updated = _status.value.copy(
            wifiEnabled = wifiOn,
            nfcSupported = nfcAdapter != null,
            nfcEnabled = nfcAdapter?.isEnabled == true,
            missingPermissions = missing,
        )
        _status.value = updated
        return updated
    }

    @Synchronized
    fun start(profile: PulseProfile, ghostMode: Boolean = ghostModeEnabled) {
        myProfile = profile
        ghostModeEnabled = ghostMode
        val shouldAdvertise = profile.discoverable && !ghostMode
        val shouldScan = shouldAdvertise || ghostMode

        if (!shouldScan) {
            stop()
            return
        }

        val radioState = refreshRadioAvailability()
        // Never use nearby permissions or Wi-Fi Direct & NSD when radios/permissions are not ready
        if (!radioState.radiosReady) {
            stop()
            return
        }

        _status.value = _status.value.copy(
            isScanning = true,
            isGhostMode = ghostMode,
        )

        startTcpAndUdp(profile, advertise = shouldAdvertise)
        startNsd(profile, advertise = shouldAdvertise)
        startWifiDirect(profile, advertise = shouldAdvertise)

        if (syncLoopJob?.isActive != true) {
            syncLoopJob = scope.launch {
                while (isActive && ((myProfile?.discoverable == true && !ghostModeEnabled) || ghostModeEnabled)) {
                    val current = myProfile
                    if (current != null && current.discoverable && !ghostModeEnabled) {
                        sendUdpBroadcastPacket(buildCompactProfilePacket(current, localTcpPort))
                        broadcastProfileToKnownPeers(current)
                    } else if (current != null && ghostModeEnabled) {
                        pullMissingPhotosFromKnownPeers()
                    }
                    delay(5_000L)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        syncLoopJob?.cancel()
        syncLoopJob = null
        stopNsd()
        stopTcpAndUdp()
        stopWifiDirect()
        peersWithPhoto.clear()
        lastPullRequestMs.clear()
        lastFullReplyMs.clear()
        _status.value = _status.value.copy(
            isScanning = false,
            isGhostMode = false,
            wifiNsdActive = false,
            wifiDirectActive = false,
        )
    }

    fun sendPacketToPeer(targetUid: String, packet: JSONObject) {
        scope.launch {
            val fullLine = packet.toString()
            val compactPacket = stripLargeMediaForUdp(packet)
            val compactLine = compactPacket.toString()
            var delivered = false

            val tcpTarget = peerTcpEndpoints[targetUid]
            if (tcpTarget != null) {
                delivered = sendTcpLine(tcpTarget.first, tcpTarget.second, fullLine)
                if (!delivered) {
                    delivered = sendUdpToHost(tcpTarget.first, compactLine)
                }
            }

            if (!delivered) {
                // Fallback broadcast over LAN if IP isn't mapped yet
                sendUdpBroadcastPacket(compactPacket)
                Log.d(TAG, "Peer $targetUid packet sent via UDP local fallback.")
            }
        }
    }

    fun handleNfcTag(tag: Tag): Boolean {
        val current = myProfile
        val canScan = current != null && ((current.discoverable && !ghostModeEnabled) || ghostModeEnabled)
        if (!canScan) return false

        return try {
            val isoDep = IsoDep.get(tag) ?: return false
            isoDep.connect()
            isoDep.timeout = 2500
            val response = isoDep.transceive(NimaNfcPayloadStore.SELECT_AID_APDU)
            isoDep.close()
            if (response.size < 2) return false
            val sw1 = response[response.size - 2].toInt() and 0xFF
            val sw2 = response[response.size - 1].toInt() and 0xFF
            if (sw1 != 0x90 || sw2 != 0x00) return false

            val jsonText = String(response, 0, response.size - 2, Charsets.UTF_8)
            val compact = JSONObject(jsonText)
            val peerUid = compact.optString("u")
            val nickname = compact.optString("n")
            if (peerUid.isBlank() || nickname.isBlank() || peerUid == myProfile?.userId) {
                return false
            }
            val hiddenCsv = compact.optString("h", "")
            val hiddenList = hiddenCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

            val normalizedPacket = JSONObject().apply {
                put("type", PACKET_PROFILE)
                put("userId", peerUid)
                put("nickname", nickname)
                if (compact.has("a")) put("age", compact.optLong("a"))
                if (compact.has("g")) put("gender", compact.optString("g"))
                if (compact.has("v")) put("vibeZone", compact.optString("v"))
                put("avatarPreset", AvatarPresets.NEBULA)
                put("discoverable", true)
                put("hiddenFromUids", JSONArray(hiddenList))
            }
            packetListener?.invoke(normalizedPacket, "NFC")
            true
        } catch (e: Exception) {
            Log.d(TAG, "NFC tag read ignored: ${e.message}")
            false
        }
    }

    private fun startTcpAndUdp(profile: PulseProfile, advertise: Boolean) {
        if (serverSocket == null || serverSocket?.isClosed == true) {
            try {
                val socket = ServerSocket(0)
                serverSocket = socket
                localTcpPort = socket.localPort
                tcpAcceptJob = scope.launch {
                    while (isActive && !socket.isClosed) {
                        try {
                            val client = socket.accept()
                            launch { handleIncomingTcpClient(client) }
                        } catch (_: Exception) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not bind local TCP socket: ${e.message}")
            }
        }

        if (udpSocket == null || udpSocket?.isClosed == true) {
            try {
                val dgram = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                udpSocket = dgram
                _status.value = _status.value.copy(wifiNsdActive = true)
                udpReceiveJob = scope.launch {
                    val buf = ByteArray(4096)
                    while (isActive && !dgram.isClosed) {
                        try {
                            val dp = DatagramPacket(buf, buf.size)
                            dgram.receive(dp)
                            val line = String(dp.data, dp.offset, dp.length, Charsets.UTF_8).trim()
                            if (line.isBlank()) continue
                            val json = JSONObject(line)
                            val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
                            if (senderUid.isBlank() || senderUid == myProfile?.userId) continue

                            val replyPort = json.optInt("tcpPort", 0)
                            val remoteAddr = dp.address
                            if (remoteAddr != null && replyPort > 0) {
                                peerTcpEndpoints[senderUid] = Pair(remoteAddr, replyPort)
                            }
                            if (json.optString("type") == PACKET_PROFILE &&
                                json.optString("avatarBase64").isNotBlank()
                            ) {
                                peersWithPhoto.add(senderUid)
                            }
                            packetListener?.invoke(json, "WIFI_UDP")

                            if (remoteAddr != null && replyPort > 0) {
                                requestFullProfileIfNeeded(senderUid, remoteAddr, replyPort)
                            }
                        } catch (_: Exception) {
                            if (dgram.isClosed) break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "UDP discovery listener warning: ${e.message}")
            }
        }

        if (advertise) {
            scope.launch {
                sendUdpBroadcastPacket(buildCompactProfilePacket(profile, localTcpPort))
            }
        }
    }

    private fun stopTcpAndUdp() {
        tcpAcceptJob?.cancel()
        tcpAcceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        localTcpPort = 0

        udpReceiveJob?.cancel()
        udpReceiveJob = null
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        udpSocket = null
    }

    private fun startNsd(profile: PulseProfile, advertise: Boolean) {
        val mgr = nsdManager ?: return

        if (advertise && registrationListener == null && localTcpPort > 0) {
            val serviceName = "NIM_${profile.userId.take(8)}"
            registeredServiceName = serviceName
            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = NSD_SERVICE_TYPE
                this.port = localTcpPort
            }
            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    registeredServiceName = info.serviceName
                    _status.value = _status.value.copy(wifiNsdActive = true)
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            registrationListener = regListener
            try {
                mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
            } catch (e: Exception) {
                Log.w(TAG, "NSD register failed: ${e.message}")
            }
        } else if (!advertise && registrationListener != null) {
            registrationListener?.let {
                try {
                    mgr.unregisterService(it)
                } catch (_: Exception) {
                }
            }
            registrationListener = null
        }

        if (discoveryListener == null) {
            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _status.value = _status.value.copy(wifiNsdActive = true)
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (service.serviceType?.contains("_nima._tcp") != true) return
                    if (service.serviceName == registeredServiceName) return
                    if (!nsdResolveInFlight.add(service.serviceName)) return
                    scope.launch {
                        nsdResolveMutex.withLock {
                            resolveNsdServiceBlocking(mgr, service)
                        }
                    }
                }

                override fun onServiceLost(service: NsdServiceInfo) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            discoveryListener = discListener
            try {
                mgr.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
            } catch (e: Exception) {
                Log.w(TAG, "NSD discover failed: ${e.message}")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdServiceBlocking(mgr: NsdManager, service: NsdServiceInfo) {
        val latch = CountDownLatch(1)
        try {
            mgr.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    nsdResolveInFlight.remove(serviceInfo.serviceName)
                    latch.countDown()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    nsdResolveInFlight.remove(serviceInfo.serviceName)
                    val host = serviceInfo.host
                    val port = serviceInfo.port
                    if (host != null && port > 0) {
                        scope.launch {
                            val me = myProfile
                            if (me != null) {
                                val pkt = if (me.discoverable && !ghostModeEnabled) {
                                    buildProfilePacket(me, localTcpPort).apply { put("needFull", true) }
                                } else {
                                    JSONObject().apply {
                                        put("type", PACKET_PING_PULL)
                                        put("tcpPort", localTcpPort)
                                        put("needFull", true)
                                    }
                                }
                                sendTcpLine(host, port, pkt.toString())
                            }
                        }
                    }
                    latch.countDown()
                }
            })
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            nsdResolveInFlight.remove(service.serviceName)
        }
    }

    private fun stopNsd() {
        registrationListener?.let {
            try {
                nsdManager?.unregisterService(it)
            } catch (_: Exception) {
            }
        }
        registrationListener = null

        discoveryListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        nsdResolveInFlight.clear()
    }

    private fun handleIncomingTcpClient(client: Socket) {
        try {
            client.soTimeout = 10_000
            val remoteAddress = client.inetAddress
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val line = reader.readLine()
            var requesterPort = 0
            var needFull = false
            var senderUid = ""

            if (!line.isNullOrBlank()) {
                val json = JSONObject(line)
                requesterPort = json.optInt("tcpPort", 0)
                needFull = json.optBoolean("needFull", false) || json.optString("type") == PACKET_PING_PULL
                if (json.optString("type") != PACKET_PING_PULL) {
                    processReceivedTcpJson(json, remoteAddress)
                    senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
                }
            }

            // Reply with our full profile (including photo) if discoverable & not in Ghost Mode
            val me = myProfile
            if (me != null && me.discoverable && !ghostModeEnabled) {
                val replyPkt = buildProfilePacket(me, localTcpPort)
                if (senderUid.isNotBlank() && !peersWithPhoto.contains(senderUid)) {
                    replyPkt.put("needFull", true)
                }
                val replyLine = replyPkt.toString()
                // Reply directly over the already-open TCP socket so photos arrive even behind NAT/firewalls
                try {
                    val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
                    writer.write(replyLine)
                    writer.newLine()
                    writer.flush()
                } catch (_: Exception) {
                }
                if (remoteAddress != null && requesterPort > 0) {
                    val replyKey = "${remoteAddress.hostAddress}:$requesterPort"
                    val now = System.currentTimeMillis()
                    val prevReply = lastFullReplyMs[replyKey] ?: 0L
                    if (needFull || (now - prevReply > 10_000L)) {
                        lastFullReplyMs[replyKey] = now
                        scope.launch {
                            sendTcpLine(remoteAddress, requesterPort, replyLine)
                        }
                    }
                }
            }
            client.close()
        } catch (_: Exception) {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun processReceivedTcpJson(json: JSONObject, remoteAddress: InetAddress?) {
        val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
        val senderPort = json.optInt("tcpPort", 0)
        if (senderUid.isBlank() || senderUid == myProfile?.userId) return
        if (senderPort > 0 && remoteAddress != null) {
            peerTcpEndpoints[senderUid] = Pair(remoteAddress, senderPort)
        }
        if (json.optString("type") == PACKET_PROFILE &&
            json.optString("avatarBase64").isNotBlank()
        ) {
            peersWithPhoto.add(senderUid)
        }
        packetListener?.invoke(json, "WIFI")
    }

    private fun requestFullProfileIfNeeded(senderUid: String, remoteAddr: InetAddress, replyPort: Int) {
        if (peersWithPhoto.contains(senderUid)) return
        val now = System.currentTimeMillis()
        val prev = lastPullRequestMs[senderUid] ?: 0L
        if (now - prev < 5_000L) return
        lastPullRequestMs[senderUid] = now

        val me = myProfile ?: return
        val pkt = if (me.discoverable && !ghostModeEnabled) {
            buildProfilePacket(me, localTcpPort).apply { put("needFull", true) }
        } else {
            JSONObject().apply {
                put("type", PACKET_PING_PULL)
                put("tcpPort", localTcpPort)
                put("needFull", true)
            }
        }
        scope.launch {
            sendTcpLine(remoteAddr, replyPort, pkt.toString())
        }
    }

    private fun pullMissingPhotosFromKnownPeers() {
        peerTcpEndpoints.forEach { (peerUid, endpoint) ->
            if (!peersWithPhoto.contains(peerUid)) {
                requestFullProfileIfNeeded(peerUid, endpoint.first, endpoint.second)
            }
        }
    }

    private fun sendTcpLine(host: InetAddress, port: Int, line: String): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 3500)
                sock.soTimeout = 5000
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                writer.write(line)
                writer.newLine()
                writer.flush()
                try {
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val replyLine = reader.readLine()
                    if (!replyLine.isNullOrBlank()) {
                        val replyJson = JSONObject(replyLine)
                        if (replyJson.optString("type") != PACKET_PING_PULL) {
                            processReceivedTcpJson(replyJson, host)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sendUdpBroadcastPacket(packet: JSONObject) {
        val socket = udpSocket ?: return
        if (socket.isClosed) return
        val bytes = packet.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > 4000) return

        val targets = mutableSetOf<InetAddress>()
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                nif.interfaceAddresses.forEach { ifAddr ->
                    ifAddr.broadcast?.let { bcast ->
                        if (bcast is Inet4Address) targets.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {
        }

        targets.forEach { addr ->
            try {
                socket.send(DatagramPacket(bytes, bytes.size, addr, UDP_DISCOVERY_PORT))
            } catch (_: Exception) {
            }
        }
    }

    private fun sendUdpToHost(host: InetAddress, line: String): Boolean {
        val socket = udpSocket ?: return false
        if (socket.isClosed) return false
        return try {
            val bytes = line.toByteArray(Charsets.UTF_8)
            if (bytes.size > 4000) return false
            socket.send(DatagramPacket(bytes, bytes.size, host, UDP_DISCOVERY_PORT))
            true
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWifiDirect(profile: PulseProfile, advertise: Boolean) {
        val manager = wifiP2pManager ?: return
        if (!hasWifiDirectPermission()) return

        try {
            if (wifiP2pChannel == null) {
                wifiP2pChannel = manager.initialize(appContext, Looper.getMainLooper(), null)
            }
            val channel = wifiP2pChannel ?: return

            if (wifiP2pReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION && hasWifiDirectPermission()) {
                            try {
                                manager.requestPeers(channel) { peers ->
                                    if ((peers?.deviceList?.size ?: 0) > 0) {
                                        _status.value = _status.value.copy(wifiDirectActive = true)
                                    }
                                }
                            } catch (_: SecurityException) {
                            }
                        }
                    }
                }
                wifiP2pReceiver = receiver
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }

            manager.clearLocalServices(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (advertise) {
                        val txtRecord = buildWifiDirectTxtRecord(profile, localTcpPort)
                        val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(
                            "nim_${profile.userId.take(8)}",
                            "_nima._tcp",
                            txtRecord,
                        )
                        try {
                            manager.addLocalService(channel, serviceInfo, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    _status.value = _status.value.copy(wifiDirectActive = true)
                                }

                                override fun onFailure(reason: Int) {
                                    Log.w(TAG, "Wi-Fi Direct addLocalService failed: $reason")
                                }
                            })
                        } catch (_: SecurityException) {
                        }
                    }
                }

                override fun onFailure(reason: Int) = Unit
            })

            val txtListener = WifiP2pManager.DnsSdTxtRecordListener { fullDomain, txtRecord, srcDevice ->
                if (!fullDomain.contains("_nima._tcp")) return@DnsSdTxtRecordListener
                parseWifiDirectTxtRecord(txtRecord, srcDevice)?.let { packet ->
                    packetListener?.invoke(packet, "WIFI_DIRECT")
                }
            }
            val servListener = WifiP2pManager.DnsSdServiceResponseListener { _, _, _ ->
                _status.value = _status.value.copy(wifiDirectActive = true)
            }
            manager.setDnsSdResponseListeners(channel, servListener, txtListener)

            if (wifiP2pJob?.isActive != true) {
                wifiP2pJob = scope.launch {
                    while (isActive && ((myProfile?.discoverable == true && !ghostModeEnabled) || ghostModeEnabled) && hasWifiDirectPermission()) {
                        try {
                            manager.clearServiceRequests(channel, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    val serviceRequest = WifiP2pDnsSdServiceRequest.newInstance()
                                    manager.addServiceRequest(channel, serviceRequest, object : WifiP2pManager.ActionListener {
                                        override fun onSuccess() {
                                            try {
                                                manager.discoverServices(channel, object : WifiP2pManager.ActionListener {
                                                    override fun onSuccess() {
                                                        _status.value = _status.value.copy(wifiDirectActive = true)
                                                    }

                                                    override fun onFailure(reason: Int) {
                                                        try {
                                                            manager.discoverPeers(channel, null)
                                                        } catch (_: SecurityException) {
                                                        }
                                                    }
                                                })
                                            } catch (_: SecurityException) {
                                            }
                                        }

                                        override fun onFailure(reason: Int) = Unit
                                    })
                                }

                                override fun onFailure(reason: Int) = Unit
                            })
                        } catch (_: SecurityException) {
                            break
                        }
                        delay(16_000L)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct warning: ${e.message}")
        }
    }

    private fun stopWifiDirect() {
        wifiP2pJob?.cancel()
        wifiP2pJob = null
        wifiP2pReceiver?.let {
            try {
                appContext.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        wifiP2pReceiver = null
        wifiP2pChannel?.let { ch ->
            try {
                wifiP2pManager?.clearLocalServices(ch, null)
                wifiP2pManager?.clearServiceRequests(ch, null)
                wifiP2pManager?.stopPeerDiscovery(ch, null)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    ch.close()
                }
            } catch (_: Exception) {
            }
        }
        wifiP2pChannel = null
    }

    private fun broadcastProfileToKnownPeers(profile: PulseProfile) {
        val fullPacket = buildProfilePacket(profile, localTcpPort).toString()
        peerTcpEndpoints.values.forEach { (host, port) ->
            sendTcpLine(host, port, fullPacket)
        }
    }

    private fun buildWifiDirectTxtRecord(profile: PulseProfile, tcpPort: Int): Map<String, String> =
        buildMap {
            put("u", profile.userId.take(36))
            put("n", profile.nickname.take(24))
            profile.age?.let { put("a", it.toString()) }
            profile.gender?.takeIf { it.isNotBlank() }?.let { put("g", it.take(20)) }
            profile.vibeZone?.takeIf { it.isNotBlank() }?.let { put("v", it.take(24)) }
            if (tcpPort > 0) put("p", tcpPort.toString())
            if (profile.hiddenFromUids.isNotEmpty()) {
                put("h", profile.hiddenFromUids.take(6).joinToString(","))
            }
        }

    private fun parseWifiDirectTxtRecord(txtRecord: Map<String, String>, srcDevice: WifiP2pDevice?): JSONObject? {
        val peerUid = txtRecord["u"]?.trim().orEmpty()
        val nickname = txtRecord["n"]?.trim().orEmpty()
        if (peerUid.isBlank() || nickname.isBlank() || peerUid == myProfile?.userId) return null
        val age = txtRecord["a"]?.toLongOrNull()
        val gender = txtRecord["g"]?.takeIf { it.isNotBlank() }
        val vibeZone = txtRecord["v"]?.takeIf { it.isNotBlank() }
        val hiddenList = txtRecord["h"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return JSONObject().apply {
            put("type", PACKET_PROFILE)
            put("userId", peerUid)
            put("nickname", nickname)
            if (age != null) put("age", age)
            if (gender != null) put("gender", gender)
            if (vibeZone != null) put("vibeZone", vibeZone)
            put("avatarPreset", AvatarPresets.NEBULA)
            put("discoverable", true)
            put("hiddenFromUids", JSONArray(hiddenList))
            if (srcDevice?.deviceAddress != null) {
                put("p2pAddr", srcDevice.deviceAddress)
            }
        }
    }

    private fun buildProfilePacket(profile: PulseProfile, tcpPort: Int): JSONObject =
        buildCompactProfilePacket(profile, tcpPort).apply {
            if (!profile.bio.isNullOrBlank()) put("bio", profile.bio)
            put("interests", JSONArray(profile.interests))
            if (!profile.avatarBase64.isNullOrBlank()) put("avatarBase64", profile.avatarBase64)
        }

    private fun buildCompactProfilePacket(profile: PulseProfile, tcpPort: Int): JSONObject =
        JSONObject().apply {
            put("type", PACKET_PROFILE)
            put("userId", profile.userId)
            put("nickname", profile.nickname.take(28))
            if (profile.age != null) put("age", profile.age)
            if (!profile.gender.isNullOrBlank()) put("gender", profile.gender.take(24))
            put("avatarPreset", profile.avatarPreset)
            if (!profile.vibeZone.isNullOrBlank()) put("vibeZone", profile.vibeZone.take(28))
            put("discoverable", profile.discoverable && !ghostModeEnabled)
            put("hiddenFromUids", JSONArray(profile.hiddenFromUids.take(20)))
            if (tcpPort > 0) put("tcpPort", tcpPort)
        }

    private fun stripLargeMediaForUdp(packet: JSONObject): JSONObject {
        val copy = JSONObject(packet.toString())
        copy.remove("avatarBase64")
        val sharedProfileRaw = copy.optString("sharedProfileJson")
        if (sharedProfileRaw.isNotBlank()) {
            try {
                val profObj = JSONObject(sharedProfileRaw)
                profObj.remove("avatarBase64")
                copy.put("sharedProfileJson", profObj.toString())
            } catch (_: Exception) {
            }
        }
        return copy
    }

    private fun hasWifiDirectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }

    companion object {
        private const val TAG = "ShortRangeTransport"
        private const val NSD_SERVICE_TYPE = "_nima._tcp."
        private const val UDP_DISCOVERY_PORT = 45454
        private const val PACKET_PING_PULL = "ping_pull"
        const val PACKET_PROFILE = "profile"

        private val activeInstances: MutableList<WeakReference<ShortRangeTransportManager>> =
            Collections.synchronizedList(mutableListOf())

        fun stopActiveInstances() {
            synchronized(activeInstances) {
                val iterator = activeInstances.iterator()
                while (iterator.hasNext()) {
                    val instance = iterator.next().get()
                    if (instance == null) {
                        iterator.remove()
                    } else {
                        instance.stop()
                    }
                }
            }
        }

        fun requiredShortRangePermissions(): List<String> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        fun missingShortRangePermissions(context: Context): List<String> =
            requiredShortRangePermissions().filter { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            }
    }
}
