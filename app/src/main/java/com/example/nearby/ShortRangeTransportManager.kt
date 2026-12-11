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
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class ShortRangeStatus(
    val isScanning: Boolean = false,
    val isGhostMode: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiNsdActive: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bleActive: Boolean = false,
    val nfcSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val missingPermissions: List<String> = emptyList(),
) {
    val radiosReady: Boolean
        get() = (wifiEnabled || bluetoothEnabled) && missingPermissions.isEmpty()
}

/**
 * Offline short-range peer transport combining:
 * 1) Wi-Fi NSD (_nima._tcp) + LAN/Hotspot UDP Broadcast (45454) + TCP socket exchange (with MulticastLock)
 * 2) Wi-Fi Direct DNS-SD local service & discovery
 * 3) Bluetooth Low Energy (BLE) Advertising + Scanning + GATT exchange (works without any Wi-Fi router)
 * 4) NFC HCE / ISO-DEP tap exchange (optional hardware)
 *
 * Zero nearby-permission, Bluetooth, Wi-Fi Direct, NSD, or MulticastLock usage when
 * Discovery & Ghost Mode are OFF or after the app is cleared from Recent Apps.
 */
class ShortRangeTransportManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdResolveMutex = Mutex()
    private val wifiP2pMutex = Mutex()

    private val _status = MutableStateFlow(ShortRangeStatus())
    val status: StateFlow<ShortRangeStatus> = _status.asStateFlow()

    @Volatile
    private var myProfile: PulseProfile? = null

    @Volatile
    private var ghostModeEnabled: Boolean = false

    @Volatile
    private var lastVisibleState: Boolean = false

    @Volatile
    private var isRunning: Boolean = false

    @Volatile
    private var activeAdvertiseState: Boolean = false

    @Volatile
    private var activeGhostState: Boolean = false

    @Volatile
    private var packetListener: ((JSONObject, String) -> Unit)? = null

    @Volatile
    private var syncTickListener: (() -> Unit)? = null

    private val peerTcpEndpoints = ConcurrentHashMap<String, Pair<InetAddress, Int>>()
    private val resolvedNsdEndpoints = ConcurrentHashMap<String, Pair<InetAddress, Int>>()
    private val peersWithPhoto = ConcurrentHashMap.newKeySet<String>()
    private val sentFullSignatureToTcpPeer = ConcurrentHashMap<String, String>()
    private val lastPullRequestMs = ConcurrentHashMap<String, Long>()
    private val lastFullReplyMs = ConcurrentHashMap<String, Long>()
    private val nsdResolveInFlight = ConcurrentHashMap.newKeySet<String>()
    private val nsdLastResolveAttemptMs = ConcurrentHashMap<String, Long>()

    // Wi-Fi NSD, MulticastLock, UDP & TCP
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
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
    private var lastNsdDiscoveryStartMs: Long = 0L

    // Wi-Fi Direct DNS-SD
    private val wifiP2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var wifiP2pChannel: WifiP2pManager.Channel? = null
    private var wifiP2pReceiver: BroadcastReceiver? = null
    private var wifiP2pJob: Job? = null
    private var lastWifiDirectTxtSignature: String? = null
    private var wifiDirectLocalServiceActive: Boolean = false
    private var p2pDnsSdListenersAttached: Boolean = false

    // Bluetooth Low Energy (BLE) transport
    private val bleTransport = BlePulseTransport(
        context = appContext,
        buildCompactProfilePacket = { prof -> buildCompactProfilePacket(prof, localTcpPort) },
        buildFullProfilePacket = { prof -> buildProfilePacket(prof, localTcpPort) },
        onPacketReceived = { json, source -> packetListener?.invoke(json, source) },
        onBleActiveChanged = { active ->
            _status.value = _status.value.copy(bleActive = active)
        },
        onPeerHeartbeat = { peerUid ->
            packetListener?.invoke(
                JSONObject().apply {
                    put("type", PACKET_HEARTBEAT)
                    put("userId", peerUid)
                },
                "BLE_HB",
            )
        },
    )

    private var syncLoopJob: Job? = null

    init {
        activeInstances.add(WeakReference(this))
        refreshRadioAvailability()
    }

    fun setPacketListener(listener: (JSONObject, String) -> Unit) {
        packetListener = listener
    }

    fun setSyncTickListener(listener: () -> Unit) {
        syncTickListener = listener
    }

    fun updateMyProfile(profile: PulseProfile?, ghostMode: Boolean = ghostModeEnabled) {
        val prevProfile = myProfile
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

        val profileChanged = prevProfile != null && profile != null && (
            prevProfile.avatarBase64 != profile.avatarBase64 ||
                prevProfile.nickname != profile.nickname ||
                prevProfile.age != profile.age ||
                prevProfile.gender != profile.gender ||
                prevProfile.vibeZone != profile.vibeZone ||
                prevProfile.bio != profile.bio ||
                prevProfile.interests != profile.interests ||
                prevProfile.hiddenFromUids != profile.hiddenFromUids
            )
        if (profileChanged) {
            sentFullSignatureToTcpPeer.clear()
            bleTransport.resetSentPhotoCache()
        }

        val wasVisible = lastVisibleState
        lastVisibleState = shouldBeVisible
        val shouldScan = shouldBeVisible || (profile != null && ghostMode)

        if (wasVisible && !shouldBeVisible && profile != null) {
            val goodbyePkt = buildCompactProfilePacket(profile, 0)
            val goodbyeLine = goodbyePkt.toString()
            val endpointsSnapshot = peerTcpEndpoints.values.toList()
            bleTransport.sendGoodbyeToKnownPeers(profile)
            scope.launch {
                sendUdpBroadcastPacket(goodbyePkt, allowEphemeral = true)
                endpointsSnapshot.forEach { (host, port) ->
                    sendTcpLine(host, port, goodbyeLine)
                }
            }
        }

        if (shouldScan && profile != null) {
            val visibilityJustChanged = wasVisible != shouldBeVisible
            start(profile, ghostMode)
            if (shouldBeVisible && (visibilityJustChanged || profileChanged || prevProfile == null)) {
                scope.launch { broadcastProfileToKnownPeers(profile, forceFull = true, includeBle = true) }
            }
        } else {
            stop()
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
            (wifiManager?.isWifiEnabled == true) ||
                (wifiManager?.wifiState == WifiManager.WIFI_STATE_ENABLING) ||
                hasActiveWifiOrApInterface()
        } catch (_: Exception) {
            false
        }
        val bleOn = bleTransport.isBluetoothEnabled()
        val missing = missingShortRangePermissions(appContext)
        val updated = _status.value.copy(
            wifiEnabled = wifiOn,
            bluetoothEnabled = bleOn,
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
        // Never use nearby permissions, Bluetooth, Wi-Fi Direct, or NSD when radios/permissions are not ready
        if (!radioState.radiosReady) {
            stop()
            return
        }

        val sameActiveMode = isRunning &&
            activeAdvertiseState == shouldAdvertise &&
            activeGhostState == ghostMode &&
            (!radioState.wifiEnabled || serverSocket?.isClosed == false)

        isRunning = true
        activeAdvertiseState = shouldAdvertise
        activeGhostState = ghostMode

        _status.value = _status.value.copy(
            isScanning = true,
            isGhostMode = ghostMode,
        )

        if (radioState.wifiEnabled) {
            if (!sameActiveMode || serverSocket?.isClosed != false) {
                startTcpAndUdp(profile, advertise = shouldAdvertise)
                startNsd(profile, advertise = shouldAdvertise)
                startWifiDirect(profile, advertise = shouldAdvertise)
            } else {
                startNsd(profile, advertise = shouldAdvertise)
                if (shouldAdvertise) {
                    val txtSig = buildWifiDirectTxtRecord(profile, localTcpPort).toString()
                    if (txtSig != lastWifiDirectTxtSignature) {
                        scope.launch { ensureWifiDirectLocalService(profile, advertise = true) }
                    }
                } else if (wifiDirectLocalServiceActive) {
                    scope.launch { ensureWifiDirectLocalService(profile, advertise = false) }
                }
            }
        } else {
            stopNsd()
            stopTcpAndUdp()
            stopWifiDirect()
            _status.value = _status.value.copy(wifiNsdActive = false, wifiDirectActive = false)
        }

        if (radioState.bluetoothEnabled) {
            bleTransport.start(profile, ghostMode)
        } else {
            bleTransport.stop()
        }

        if (syncLoopJob?.isActive != true) {
            syncLoopJob = scope.launch {
                var loopCount = 0
                while (isActive && ((myProfile?.discoverable == true && !ghostModeEnabled) || ghostModeEnabled)) {
                    val current = myProfile
                    val latestRadios = refreshRadioAvailability()
                    if (current != null && latestRadios.radiosReady) {
                        val adv = current.discoverable && !ghostModeEnabled
                        if (latestRadios.bluetoothEnabled) {
                            bleTransport.start(current, ghostModeEnabled)
                        } else {
                            bleTransport.stop()
                        }
                        if (latestRadios.wifiEnabled && hasWifiDirectPermission()) {
                            if (serverSocket == null || serverSocket?.isClosed == true) {
                                startTcpAndUdp(current, advertise = adv)
                                startNsd(current, advertise = adv)
                                startWifiDirect(current, advertise = adv)
                            } else if (discoveryListener == null || (adv && registrationListener == null && localTcpPort > 0)) {
                                startNsd(current, advertise = adv)
                            }
                            if (adv) {
                                sendUdpBroadcastPacket(buildCompactProfilePacket(current, localTcpPort))
                                broadcastProfileToKnownPeers(
                                    profile = current,
                                    forceFull = false,
                                    includeBle = (loopCount % 4 == 0),
                                )
                                handshakePendingNsdEndpoints(current, advertise = true)
                            } else if (ghostModeEnabled) {
                                handshakePendingNsdEndpoints(current, advertise = false)
                                pullMissingPhotosFromKnownPeers()
                            }
                        } else if (adv && latestRadios.bluetoothEnabled && loopCount % 4 == 0) {
                            bleTransport.broadcastProfileToKnownPeers(current, forceFullPhoto = false)
                        }
                        syncTickListener?.invoke()
                    }
                    loopCount++
                    delay(4_000L)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        isRunning = false
        activeAdvertiseState = false
        activeGhostState = false
        syncLoopJob?.cancel()
        syncLoopJob = null
        stopNsd()
        stopTcpAndUdp()
        stopWifiDirect()
        bleTransport.stop()
        peersWithPhoto.clear()
        sentFullSignatureToTcpPeer.clear()
        resolvedNsdEndpoints.clear()
        lastPullRequestMs.clear()
        lastFullReplyMs.clear()
        nsdLastResolveAttemptMs.clear()
        _status.value = _status.value.copy(
            isScanning = false,
            isGhostMode = false,
            wifiNsdActive = false,
            wifiDirectActive = false,
            bleActive = false,
        )
    }

    fun sendPacketToPeer(targetUid: String, packet: JSONObject) {
        scope.launch {
            val fullLine = packet.toString()
            val compactPacket = stripLargeMediaForUdp(packet)
            val tcpTarget = peerTcpEndpoints[targetUid]

            val tcpDeferred = if (tcpTarget != null) {
                async { sendTcpLine(tcpTarget.first, tcpTarget.second, fullLine, connectTimeoutMs = 2_500) }
            } else {
                null
            }
            val bleDeferred = if (bleTransport.isBluetoothEnabled() && bleTransport.hasBlePermissions()) {
                async { bleTransport.sendPacketToPeerSync(targetUid, packet) }
            } else {
                null
            }

            val tcpOk = tcpDeferred?.await() ?: false
            val bleOk = bleDeferred?.await() ?: false

            if (!tcpOk && !bleOk) {
                if (tcpTarget != null) {
                    sendUdpToHost(tcpTarget.first, compactPacket.toString())
                }
                sendUdpBroadcastPacket(compactPacket)
                delay(500L)
                val freshTcp = peerTcpEndpoints[targetUid]
                val retryTcp = if (freshTcp != null) {
                    sendTcpLine(freshTcp.first, freshTcp.second, fullLine, connectTimeoutMs = 2_500)
                } else {
                    false
                }
                val retryBle = if (!retryTcp && bleTransport.isBluetoothEnabled() && bleTransport.hasBlePermissions()) {
                    bleTransport.sendPacketToPeerSync(targetUid, packet)
                } else {
                    false
                }
                Log.d(TAG, "Peer $targetUid fallback retry: tcp=$retryTcp ble=$retryBle")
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

    private fun acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("nim_radar_multicast")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire MulticastLock: ${e.message}")
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    private fun startTcpAndUdp(profile: PulseProfile, advertise: Boolean) {
        acquireMulticastLock()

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
                                bleTransport.markPeerHasPhoto(senderUid)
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

        releaseMulticastLock()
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

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "NSD registration failed: $errorCode")
                    registrationListener = null
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    registrationListener = null
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    registrationListener = null
                }
            }
            registrationListener = regListener
            try {
                mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
            } catch (e: Exception) {
                registrationListener = null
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

        val now = System.currentTimeMillis()
        if (discoveryListener == null && now - lastNsdDiscoveryStartMs >= 2_500L) {
            lastNsdDiscoveryStartMs = now
            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _status.value = _status.value.copy(wifiNsdActive = true)
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (service.serviceType?.contains("_nima._tcp", ignoreCase = true) != true) return
                    val selfPrefix = myProfile?.userId?.take(8)?.let { "NIM_$it" }
                    if (service.serviceName == registeredServiceName ||
                        (selfPrefix != null && service.serviceName.startsWith(selfPrefix))
                    ) {
                        return
                    }
                    val lastAttempt = nsdLastResolveAttemptMs[service.serviceName] ?: 0L
                    if (System.currentTimeMillis() - lastAttempt < 6_000L) return
                    if (!nsdResolveInFlight.add(service.serviceName)) return
                    nsdLastResolveAttemptMs[service.serviceName] = System.currentTimeMillis()

                    scope.launch {
                        nsdResolveMutex.withLock {
                            resolveNsdServiceBlocking(mgr, service)
                        }
                    }
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    resolvedNsdEndpoints.remove(service.serviceName)
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    discoveryListener = null
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "NSD startDiscoveryFailed: $errorCode")
                    discoveryListener = null
                    try {
                        mgr.stopServiceDiscovery(this)
                    } catch (_: Exception) {
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    discoveryListener = null
                    try {
                        mgr.stopServiceDiscovery(this)
                    } catch (_: Exception) {
                    }
                }
            }
            discoveryListener = discListener
            try {
                mgr.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
            } catch (e: Exception) {
                discoveryListener = null
                Log.w(TAG, "NSD discover failed: ${e.message}")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractPreferredHost(serviceInfo: NsdServiceInfo): InetAddress? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val addrs = serviceInfo.hostAddresses
            val ipv4 = addrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            if (ipv4 != null) return ipv4
            val nonLoopback = addrs.firstOrNull { !it.isLoopbackAddress }
            if (nonLoopback != null) return nonLoopback
        }
        return serviceInfo.host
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
                    val host = extractPreferredHost(serviceInfo)
                    val port = serviceInfo.port
                    if (host != null && port > 0) {
                        resolvedNsdEndpoints[serviceInfo.serviceName] = Pair(host, port)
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
            latch.await(3500, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            nsdResolveInFlight.remove(service.serviceName)
        }
    }

    private fun handshakePendingNsdEndpoints(me: PulseProfile, advertise: Boolean) {
        if (resolvedNsdEndpoints.isEmpty()) return
        val pkt = if (advertise) {
            buildProfilePacket(me, localTcpPort).apply { put("needFull", true) }.toString()
        } else {
            JSONObject().apply {
                put("type", PACKET_PING_PULL)
                put("tcpPort", localTcpPort)
                put("needFull", true)
            }.toString()
        }
        resolvedNsdEndpoints.values.toList().forEach { (host, port) ->
            val alreadyMappedWithPhoto = peerTcpEndpoints.entries.any { (uid, ep) ->
                ep.first == host && ep.second == port && peersWithPhoto.contains(uid)
            }
            if (!alreadyMappedWithPhoto) {
                sendTcpLine(host, port, pkt)
            }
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
        nsdLastResolveAttemptMs.clear()
        lastNsdDiscoveryStartMs = 0L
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
            bleTransport.markPeerHasPhoto(senderUid)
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

    private fun sendTcpLine(
        host: InetAddress,
        port: Int,
        line: String,
        connectTimeoutMs: Int = 2_500,
    ): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
                sock.soTimeout = 8_000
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

    private fun sendUdpBroadcastPacket(packet: JSONObject, allowEphemeral: Boolean = false) {
        val activeSocket = udpSocket?.takeIf { !it.isClosed }
        val ephemeral = if (activeSocket == null && allowEphemeral) {
            try {
                DatagramSocket().apply { broadcast = true }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val socket = activeSocket ?: ephemeral ?: return
        val bytes = packet.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > 4000) {
            ephemeral?.close()
            return
        }

        val targets = mutableSetOf<InetAddress>()
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                nif.interfaceAddresses.forEach { ifAddr ->
                    val bcast = ifAddr.broadcast
                    if (bcast is Inet4Address) {
                        targets.add(bcast)
                    } else if (ifAddr.address is Inet4Address && ifAddr.networkPrefixLength in 1..30) {
                        try {
                            val addrInt = ByteBuffer.wrap(ifAddr.address.address).int
                            val mask = -1 shl (32 - ifAddr.networkPrefixLength.toInt())
                            val directedInt = addrInt or mask.inv()
                            val directedBytes = ByteBuffer.allocate(4).putInt(directedInt).array()
                            targets.add(InetAddress.getByAddress(directedBytes))
                        } catch (_: Exception) {
                        }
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
        ephemeral?.close()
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
                p2pDnsSdListenersAttached = false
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

            if (!p2pDnsSdListenersAttached) {
                val txtListener = WifiP2pManager.DnsSdTxtRecordListener { fullDomain, txtRecord, srcDevice ->
                    if (!fullDomain.contains("_nima._tcp", ignoreCase = true)) return@DnsSdTxtRecordListener
                    parseWifiDirectTxtRecord(txtRecord, srcDevice)?.let { packet ->
                        _status.value = _status.value.copy(wifiDirectActive = true)
                        packetListener?.invoke(packet, "WIFI_DIRECT")
                    }
                }
                val servListener = WifiP2pManager.DnsSdServiceResponseListener { _, registrationType, _ ->
                    if (registrationType.contains("_nima._tcp", ignoreCase = true)) {
                        _status.value = _status.value.copy(wifiDirectActive = true)
                    }
                }
                manager.setDnsSdResponseListeners(channel, servListener, txtListener)
                p2pDnsSdListenersAttached = true
            }

            if (wifiP2pJob?.isActive != true) {
                wifiP2pJob = scope.launch {
                    val initProfile = myProfile ?: profile
                    ensureWifiDirectLocalService(initProfile, advertise = initProfile.discoverable && !ghostModeEnabled)

                    while (isActive && ((myProfile?.discoverable == true && !ghostModeEnabled) || ghostModeEnabled) && hasWifiDirectPermission()) {
                        val activeProfile = myProfile
                        val shouldAdv = activeProfile != null && activeProfile.discoverable && !ghostModeEnabled
                        if (activeProfile != null) {
                            val desiredSig = buildWifiDirectTxtRecord(activeProfile, localTcpPort).toString()
                            if (shouldAdv != wifiDirectLocalServiceActive ||
                                (shouldAdv && desiredSig != lastWifiDirectTxtSignature)
                            ) {
                                ensureWifiDirectLocalService(activeProfile, advertise = shouldAdv)
                            }
                        }
                        runWifiDirectDiscoveryCycle(manager, channel)
                        delay(12_000L)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct warning: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun ensureWifiDirectLocalService(profile: PulseProfile, advertise: Boolean) {
        val manager = wifiP2pManager ?: return
        val channel = wifiP2pChannel ?: return
        if (!hasWifiDirectPermission()) return

        wifiP2pMutex.withLock {
            val txtRecord = buildWifiDirectTxtRecord(profile, localTcpPort)
            val txtSig = txtRecord.toString()
            if (advertise && wifiDirectLocalServiceActive && txtSig == lastWifiDirectTxtSignature) {
                return
            }

            val clearRes = p2pAwaitAction { listener ->
                manager.clearLocalServices(channel, listener)
            }
            if (clearRes == WifiP2pManager.BUSY) {
                delay(1_000L)
                p2pAwaitAction { listener -> manager.clearLocalServices(channel, listener) }
            }
            wifiDirectLocalServiceActive = false
            lastWifiDirectTxtSignature = null

            if (!advertise) return

            delay(150L)
            val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(
                "nim_${profile.userId.take(8)}",
                "_nima._tcp",
                txtRecord,
            )
            repeat(2) { attempt ->
                val addRes = p2pAwaitAction { listener ->
                    manager.addLocalService(channel, serviceInfo, listener)
                }
                if (addRes == P2P_ACTION_OK) {
                    wifiDirectLocalServiceActive = true
                    lastWifiDirectTxtSignature = txtSig
                    _status.value = _status.value.copy(wifiDirectActive = true)
                    return
                }
                if (addRes == WifiP2pManager.BUSY && attempt == 0) {
                    delay(1_200L)
                } else {
                    Log.w(TAG, "Wi-Fi Direct addLocalService result=$addRes")
                    return
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runWifiDirectDiscoveryCycle(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        if (!hasWifiDirectPermission()) return
        wifiP2pMutex.withLock {
            try {
                p2pAwaitAction { listener -> manager.clearServiceRequests(channel, listener) }
                delay(150L)
                val reqRes = p2pAwaitAction { listener ->
                    manager.addServiceRequest(channel, WifiP2pDnsSdServiceRequest.newInstance(), listener)
                }
                if (reqRes != P2P_ACTION_OK) {
                    delay(800L)
                    p2pAwaitAction { listener ->
                        manager.addServiceRequest(channel, WifiP2pDnsSdServiceRequest.newInstance(), listener)
                    }
                }
                delay(150L)
                repeat(2) { attempt ->
                    val discRes = p2pAwaitAction { listener ->
                        manager.discoverServices(channel, listener)
                    }
                    if (discRes == P2P_ACTION_OK) {
                        _status.value = _status.value.copy(wifiDirectActive = true)
                        return
                    }
                    if (discRes == WifiP2pManager.BUSY && attempt == 0) {
                        delay(1_500L)
                    } else {
                        Log.w(TAG, "Wi-Fi Direct discoverServices result=$discRes")
                        return
                    }
                }
            } catch (_: SecurityException) {
            }
        }
    }

    private suspend fun p2pAwaitAction(
        invoke: (WifiP2pManager.ActionListener) -> Unit,
    ): Int {
        return withTimeoutOrNull(4_500L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (cont.isActive) cont.resume(P2P_ACTION_OK)
                    }

                    override fun onFailure(reason: Int) {
                        if (cont.isActive) cont.resume(reason)
                    }
                }
                try {
                    invoke(listener)
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(WifiP2pManager.ERROR)
                }
            }
        } ?: WifiP2pManager.BUSY
    }

    private fun stopWifiDirect() {
        wifiP2pJob?.cancel()
        wifiP2pJob = null
        wifiDirectLocalServiceActive = false
        lastWifiDirectTxtSignature = null
        p2pDnsSdListenersAttached = false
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

    private fun profileSignature(profile: PulseProfile, tcpPort: Int): String =
        "${profile.nickname}|${profile.age}|${profile.gender}|${profile.bio}|" +
            "${profile.interests.joinToString()}|${profile.avatarPreset}|" +
            "${profile.avatarBase64?.hashCode()}|${profile.vibeZone}|" +
            "${profile.hiddenFromUids.joinToString()}|$tcpPort"

    private fun profileTimestamp(profile: PulseProfile): Long =
        profile.updatedAt?.toDate()?.time ?: System.currentTimeMillis()

    private fun broadcastProfileToKnownPeers(
        profile: PulseProfile,
        forceFull: Boolean = false,
        includeBle: Boolean = true,
    ) {
        val fullSig = profileSignature(profile, localTcpPort)
        val fullPacket = buildProfilePacket(profile, localTcpPort).toString()
        val compactPacket = buildCompactProfilePacket(profile, localTcpPort).toString()
        peerTcpEndpoints.entries.toList().forEach { (uid, endpoint) ->
            val needFull = forceFull || sentFullSignatureToTcpPeer[uid] != fullSig
            val line = if (needFull) fullPacket else compactPacket
            if (sendTcpLine(endpoint.first, endpoint.second, line) && needFull) {
                sentFullSignatureToTcpPeer[uid] = fullSig
            }
        }
        if (includeBle) {
            bleTransport.broadcastProfileToKnownPeers(profile, forceFullPhoto = forceFull)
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
            put("t", profileTimestamp(profile).toString())
            if (profile.hiddenFromUids.isNotEmpty()) {
                put("h", profile.hiddenFromUids.take(4).joinToString(","))
            }
        }

    private fun parseWifiDirectTxtRecord(txtRecord: Map<String, String>, srcDevice: WifiP2pDevice?): JSONObject? {
        fun field(key: String): String? =
            txtRecord[key] ?: txtRecord.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

        val peerUid = field("u")?.trim().orEmpty()
        val nickname = field("n")?.trim().orEmpty()
        if (peerUid.isBlank() || nickname.isBlank() || peerUid == myProfile?.userId) return null
        val age = field("a")?.toLongOrNull()
        val gender = field("g")?.takeIf { it.isNotBlank() }
        val vibeZone = field("v")?.takeIf { it.isNotBlank() }
        val ts = field("t")?.toLongOrNull()
        val hiddenList = field("h")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return JSONObject().apply {
            put("type", PACKET_PROFILE)
            put("userId", peerUid)
            put("nickname", nickname)
            if (age != null) put("age", age)
            if (gender != null) put("gender", gender)
            if (vibeZone != null) put("vibeZone", vibeZone)
            if (ts != null) put("ts", ts)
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
            put("ts", profileTimestamp(profile))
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

    private fun hasActiveWifiOrApInterface(): Boolean {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val looksLikeWifi = name.startsWith("wlan") ||
                    name.startsWith("ap") ||
                    name.startsWith("swlan") ||
                    name.startsWith("p2p")
                if (!looksLikeWifi) continue
                val hasIpv4 = nif.interfaceAddresses.any { it.address is Inet4Address }
                if (hasIpv4) return true
            }
            false
        } catch (_: Exception) {
            false
        }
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
        private const val P2P_ACTION_OK = -1
        const val PACKET_PROFILE = "profile"
        const val PACKET_HEARTBEAT = "peer_heartbeat"

        @Volatile
        private var sharedInstance: ShortRangeTransportManager? = null

        fun getInstance(context: Context): ShortRangeTransportManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: ShortRangeTransportManager(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }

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
            return when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> listOf(
                    Manifest.permission.NEARBY_WIFI_DEVICES,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> listOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
                else -> listOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            }
        }

        fun missingShortRangePermissions(context: Context): List<String> =
            requiredShortRangePermissions().filter { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            }
    }
}
