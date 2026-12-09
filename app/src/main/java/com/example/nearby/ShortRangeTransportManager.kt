package com.example.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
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
import android.os.ParcelUuid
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class ShortRangeStatus(
    val isScanning: Boolean = false,
    val isGhostMode: Boolean = false,
    val wifiEnabled: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val wifiNsdActive: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val bleActive: Boolean = false,
    val bluetoothRfcommActive: Boolean = false,
    val nfcSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val missingPermissions: List<String> = emptyList(),
) {
    val radiosReady: Boolean
        get() = wifiEnabled && bluetoothEnabled && missingPermissions.isEmpty()
}

/**
 * Offline short-range peer transport combining:
 * 1) Wi-Fi NSD (_nima._tcp) + LAN/Hotspot UDP Broadcast (45454) + TCP socket exchange
 * 2) Wi-Fi Direct DNS-SD local service & discovery (works without any Wi-Fi router)
 * 3) BLE GATT Server/Client + BLE Advertising (< 31 bytes) & Scanning + Insecure RFCOMM
 * 4) NFC HCE / ISO-DEP tap exchange
 *
 * Supports Ghost Mode: active scanning with ZERO outgoing broadcasts/advertising.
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
    private var packetListener: ((JSONObject, String) -> Unit)? = null

    private val peerTcpEndpoints = ConcurrentHashMap<String, Pair<InetAddress, Int>>()
    private val peerBtAddresses = ConcurrentHashMap<String, String>()
    private val peerBleDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val recentBleConnectMs = ConcurrentHashMap<String, Long>()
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
    private var wifiP2pServiceRegistered = false

    // Bluetooth / BLE GATT
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter
    private var bleAdvertiser: BluetoothLeAdvertiser? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null
    private var gattServer: BluetoothGattServer? = null
    private var btServerSocket: BluetoothServerSocket? = null
    private var btAcceptJob: Job? = null

    private var syncLoopJob: Job? = null

    init {
        refreshRadioAvailability()
    }

    fun setPacketListener(listener: (JSONObject, String) -> Unit) {
        packetListener = listener
    }

    @Volatile
    private var lastVisibleState: Boolean = false

    fun updateMyProfile(profile: PulseProfile?, ghostMode: Boolean = ghostModeEnabled) {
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
        val btOn = try {
            bluetoothAdapter?.isEnabled == true
        } catch (_: Exception) {
            false
        }
        val missing = missingShortRangePermissions(appContext)
        val updated = _status.value.copy(
            wifiEnabled = wifiOn,
            bluetoothEnabled = btOn,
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
        val radioState = refreshRadioAvailability()
        val shouldAdvertise = profile.discoverable && !ghostMode
        val shouldScan = shouldAdvertise || ghostMode

        if (!shouldScan) {
            stop()
            return
        }

        if (!radioState.radiosReady) {
            Log.w(TAG, "Radios not ready (wifi=${radioState.wifiEnabled}, bt=${radioState.bluetoothEnabled}, missing=${radioState.missingPermissions.size})")
        }

        // Restart Wi-Fi / BT services cleanly when mode switches between Visible and Ghost
        _status.value = _status.value.copy(
            isScanning = true,
            isGhostMode = ghostMode,
        )

        startTcpAndUdp(profile, advertise = shouldAdvertise)
        startNsd(profile, advertise = shouldAdvertise)
        startWifiDirect(profile, advertise = shouldAdvertise)
        startBleAndRfcomm(profile, advertise = shouldAdvertise)

        if (syncLoopJob?.isActive != true) {
            syncLoopJob = scope.launch {
                while (isActive && ((myProfile?.discoverable == true && !ghostModeEnabled) || ghostModeEnabled)) {
                    val current = myProfile
                    if (current != null && current.discoverable && !ghostModeEnabled) {
                        sendUdpBroadcastPacket(buildCompactProfilePacket(current, localTcpPort))
                        broadcastProfileToKnownPeers(current)
                    }
                    delay(6_000L)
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
        stopBleAndRfcomm()
        _status.value = _status.value.copy(
            isScanning = false,
            isGhostMode = false,
            wifiNsdActive = false,
            wifiDirectActive = false,
            bleActive = false,
            bluetoothRfcommActive = false,
        )
    }

    fun sendPacketToPeer(targetUid: String, packet: JSONObject) {
        scope.launch {
            val fullLine = packet.toString()
            val compactLine = stripLargeMediaForBle(packet).toString()
            var delivered = false

            val tcpTarget = peerTcpEndpoints[targetUid]
            if (tcpTarget != null) {
                delivered = sendTcpLine(tcpTarget.first, tcpTarget.second, fullLine)
                if (!delivered) {
                    delivered = sendUdpToHost(tcpTarget.first, compactLine)
                }
            }

            if (!delivered) {
                val bleDevice = peerBleDevices[targetUid]
                if (bleDevice != null && hasBluetoothConnectPermission()) {
                    delivered = sendPacketViaBleGatt(bleDevice, compactLine)
                }
            }

            if (!delivered) {
                val btAddr = peerBtAddresses[targetUid]
                if (btAddr != null && hasBluetoothConnectPermission()) {
                    delivered = sendBtLine(btAddr, fullLine)
                }
            }

            if (!delivered) {
                // Fallback broadcast over LAN if IP isn't mapped yet
                sendUdpBroadcastPacket(JSONObject(compactLine))
                Log.d(TAG, "Peer $targetUid packet queued via UDP/local fallback.")
            }
        }
    }

    fun handleNfcTag(tag: Tag): Boolean {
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
                            val isNewPeer = !peerTcpEndpoints.containsKey(senderUid)
                            if (remoteAddr != null && replyPort > 0) {
                                peerTcpEndpoints[senderUid] = Pair(remoteAddr, replyPort)
                            }
                            packetListener?.invoke(json, "WIFI_UDP")

                            // If we are discoverable and saw a new Wi-Fi peer, push our full profile (including avatar photo) via TCP
                            val me = myProfile
                            if (isNewPeer && advertise && me != null && remoteAddr != null && replyPort > 0) {
                                launch {
                                    sendTcpLine(remoteAddr, replyPort, buildProfilePacket(me, localTcpPort).toString())
                                }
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

        // Register NSD service only when NOT in Ghost Mode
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

        // Always discover services when Discoverable OR in Ghost Mode
        if (discoveryListener == null) {
            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _status.value = _status.value.copy(wifiNsdActive = true)
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    // Android returns "_nima._tcp" (without trailing dot) on many OEMs!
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
                                // Send pull request or full profile depending on Ghost Mode
                                val pkt = if (me.discoverable && !ghostModeEnabled) {
                                    buildProfilePacket(me, localTcpPort)
                                } else {
                                    JSONObject().apply {
                                        put("type", PACKET_PING_PULL)
                                        put("tcpPort", localTcpPort)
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
            client.soTimeout = 5000
            val remoteAddress = client.inetAddress
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val line = reader.readLine()
            var requesterPort = 0
            if (!line.isNullOrBlank()) {
                val json = JSONObject(line)
                requesterPort = json.optInt("tcpPort", 0)
                if (json.optString("type") != PACKET_PING_PULL) {
                    val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
                    if (senderUid.isNotBlank() && requesterPort > 0 && remoteAddress != null) {
                        peerTcpEndpoints[senderUid] = Pair(remoteAddress, requesterPort)
                    }
                    packetListener?.invoke(json, "WIFI")
                }
            }
            // Reply with our profile ONLY if not in Ghost Mode & discoverable
            val me = myProfile
            if (me != null && me.discoverable && !ghostModeEnabled && remoteAddress != null && requesterPort > 0) {
                scope.launch {
                    sendTcpLine(remoteAddress, requesterPort, buildProfilePacket(me, localTcpPort).toString())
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

    private fun sendTcpLine(host: InetAddress, port: Int, line: String): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 2500)
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                writer.write(line)
                writer.newLine()
                writer.flush()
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

            // Register DNS-SD local service with compact profile TXT record ONLY if discoverable & not in Ghost Mode
            manager.clearLocalServices(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    wifiP2pServiceRegistered = false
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
                                    wifiP2pServiceRegistered = true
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

            // Attach DNS-SD TXT & service response listeners so nearby phones exchange profiles WITHOUT router/pairing!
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
                                                        // Fallback peer discovery keeps radio alive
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
                        delay(18_000L)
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
            } catch (_: Exception) {
            }
        }
        wifiP2pServiceRegistered = false
    }

    @SuppressLint("MissingPermission")
    private fun startBleAndRfcomm(profile: PulseProfile, advertise: Boolean) {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        // 1. BLE GATT Server (connectable without pairing!) only when NOT in Ghost Mode
        if (advertise && hasBluetoothConnectPermission() && gattServer == null) {
            try {
                val callback = object : BluetoothGattServerCallback() {
                    @Suppress("DEPRECATION")
                    override fun onCharacteristicReadRequest(
                        device: BluetoothDevice?,
                        requestId: Int,
                        offset: Int,
                        characteristic: BluetoothGattCharacteristic?,
                    ) {
                        val me = myProfile
                        if (characteristic?.uuid != NIM_CHAR_UUID || me == null || !me.discoverable || ghostModeEnabled) {
                            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                            return
                        }
                        val bytes = buildCompactProfilePacket(me, localTcpPort).toString().toByteArray(Charsets.UTF_8)
                        val slice = if (offset >= bytes.size) ByteArray(0) else bytes.copyOfRange(offset, bytes.size)
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
                    }

                    @Suppress("DEPRECATION")
                    override fun onCharacteristicWriteRequest(
                        device: BluetoothDevice?,
                        requestId: Int,
                        characteristic: BluetoothGattCharacteristic?,
                        preparedWrite: Boolean,
                        responseNeeded: Boolean,
                        offset: Int,
                        value: ByteArray?,
                    ) {
                        if (characteristic?.uuid == NIM_CHAR_UUID && value != null) {
                            try {
                                val json = JSONObject(String(value, Charsets.UTF_8))
                                val peerUid = json.optString("userId").ifBlank { json.optString("senderId") }
                                if (peerUid.isNotBlank() && device != null) {
                                    peerBleDevices[peerUid] = device
                                }
                                packetListener?.invoke(json, "BLE")
                            } catch (_: Exception) {
                            }
                        }
                        if (responseNeeded) {
                            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                        }
                    }
                }
                val server = bluetoothManager?.openGattServer(appContext, callback)
                if (server != null) {
                    val service = BluetoothGattService(NIM_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
                    val char = BluetoothGattCharacteristic(
                        NIM_CHAR_UUID,
                        BluetoothGattCharacteristic.PROPERTY_READ or
                            BluetoothGattCharacteristic.PROPERTY_WRITE or
                            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                        BluetoothGattCharacteristic.PERMISSION_READ or
                            BluetoothGattCharacteristic.PERMISSION_WRITE,
                    )
                    service.addCharacteristic(char)
                    server.addService(service)
                    gattServer = server
                    _status.value = _status.value.copy(bleActive = true)
                }
            } catch (e: Exception) {
                Log.w(TAG, "BLE GATT server warning: ${e.message}")
            }
        } else if (!advertise && gattServer != null) {
            try {
                gattServer?.close()
            } catch (_: Exception) {
            }
            gattServer = null
        }

        // 2. Insecure RFCOMM Server ONLY when NOT in Ghost Mode
        if (advertise && hasBluetoothConnectPermission() && btAcceptJob?.isActive != true) {
            try {
                val server = adapter.listenUsingInsecureRfcommWithServiceRecord("NIM_Pulse", NIM_SERVICE_UUID)
                btServerSocket = server
                _status.value = _status.value.copy(bluetoothRfcommActive = true)
                btAcceptJob = scope.launch {
                    while (isActive) {
                        try {
                            val socket = server.accept()
                            launch {
                                try {
                                    val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                                    val line = reader.readLine()
                                    if (!line.isNullOrBlank()) {
                                        val json = JSONObject(line)
                                        val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
                                        val remoteDevice = socket.remoteDevice
                                        if (senderUid.isNotBlank() && remoteDevice?.address != null) {
                                            peerBtAddresses[senderUid] = remoteDevice.address
                                        }
                                        packetListener?.invoke(json, "BLUETOOTH")
                                    }
                                    val me = myProfile
                                    if (me != null && me.discoverable && !ghostModeEnabled) {
                                        val writer = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
                                        writer.write(buildProfilePacket(me, localTcpPort).toString())
                                        writer.newLine()
                                        writer.flush()
                                    }
                                    socket.close()
                                } catch (_: Exception) {
                                    try {
                                        socket.close()
                                    } catch (_: Exception) {
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "BT RFCOMM listen warning: ${e.message}")
            }
        } else if (!advertise) {
            btAcceptJob?.cancel()
            btAcceptJob = null
            try {
                btServerSocket?.close()
            } catch (_: Exception) {
            }
            btServerSocket = null
        }

        // 3. BLE Advertiser (< 31 byte strict payload!) ONLY when NOT in Ghost Mode
        if (advertise && hasBluetoothAdvertisePermission() && advertiseCallback == null) {
            try {
                val advertiser = adapter.bluetoothLeAdvertiser
                bleAdvertiser = advertiser
                if (advertiser != null) {
                    val settings = AdvertiseSettings.Builder()
                        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                        .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                        .setConnectable(true)
                        .build()
                    // Keep primary packet strictly 18 bytes (UUID only) so ADVERTISE_FAILED_DATA_TOO_LARGE never occurs!
                    val data = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .setIncludeTxPowerLevel(false)
                        .addServiceUuid(ParcelUuid(NIM_SERVICE_UUID))
                        .build()
                    val scanResponse = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .addServiceData(
                            ParcelUuid(NIM_SERVICE_UUID),
                            profile.userId.take(8).toByteArray(Charsets.UTF_8),
                        )
                        .build()
                    val cb = object : AdvertiseCallback() {
                        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                            _status.value = _status.value.copy(bleActive = true)
                        }

                        override fun onStartFailure(errorCode: Int) {
                            Log.w(TAG, "BLE advertise failure: $errorCode")
                        }
                    }
                    advertiseCallback = cb
                    advertiser.startAdvertising(settings, data, scanResponse, cb)
                }
            } catch (e: Exception) {
                Log.w(TAG, "BLE advertise warning: ${e.message}")
            }
        } else if (!advertise && advertiseCallback != null) {
            try {
                if (hasBluetoothAdvertisePermission()) {
                    advertiseCallback?.let { bleAdvertiser?.stopAdvertising(it) }
                }
            } catch (_: Exception) {
            }
            advertiseCallback = null
        }

        // 4. BLE Scanner (active in BOTH Discoverable and Ghost Mode)
        if (hasBluetoothScanPermission() && scanCallback == null) {
            try {
                val scanner = adapter.bluetoothLeScanner
                bleScanner = scanner
                if (scanner != null) {
                    val filter = ScanFilter.Builder()
                        .setServiceUuid(ParcelUuid(NIM_SERVICE_UUID))
                        .build()
                    val settings = ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build()
                    val cb = object : ScanCallback() {
                        override fun onScanResult(callbackType: Int, result: ScanResult?) {
                            val device = result?.device ?: return
                            onBleDeviceDiscovered(device)
                        }

                        override fun onScanFailed(errorCode: Int) {
                            Log.w(TAG, "BLE scan failure: $errorCode")
                        }
                    }
                    scanCallback = cb
                    scanner.startScan(listOf(filter), settings, cb)
                    _status.value = _status.value.copy(bleActive = true)
                }
            } catch (e: Exception) {
                Log.w(TAG, "BLE scan warning: ${e.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun onBleDeviceDiscovered(device: BluetoothDevice) {
        if (!hasBluetoothConnectPermission()) return
        val addr = device.address ?: return
        val now = System.currentTimeMillis()
        val prev = recentBleConnectMs[addr] ?: 0L
        if (now - prev < 12_000L) return
        recentBleConnectMs[addr] = now

        val me = myProfile ?: return
        val shouldWriteMine = me.discoverable && !ghostModeEnabled

        scope.launch(Dispatchers.Main) {
            try {
                device.connectGatt(
                    appContext,
                    false,
                    object : BluetoothGattCallback() {
                        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                            if (newState == BluetoothProfile.STATE_CONNECTED) {
                                gatt.requestMtu(512)
                            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                                gatt.close()
                            }
                        }

                        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                            gatt.discoverServices()
                        }

                        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                            if (status != BluetoothGatt.GATT_SUCCESS) {
                                gatt.disconnect()
                                return
                            }
                            val char = gatt.getService(NIM_SERVICE_UUID)?.getCharacteristic(NIM_CHAR_UUID)
                            if (char == null) {
                                gatt.disconnect()
                                return
                            }
                            @Suppress("DEPRECATION")
                            gatt.readCharacteristic(char)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onCharacteristicRead(
                            gatt: BluetoothGatt,
                            characteristic: BluetoothGattCharacteristic,
                            status: Int,
                        ) {
                            @Suppress("DEPRECATION")
                            val data = characteristic.value
                            if (status == BluetoothGatt.GATT_SUCCESS && data != null && data.isNotEmpty()) {
                                try {
                                    val json = JSONObject(String(data, Charsets.UTF_8))
                                    val peerUid = json.optString("userId")
                                    if (peerUid.isNotBlank()) {
                                        peerBleDevices[peerUid] = device
                                    }
                                    packetListener?.invoke(json, "BLE")
                                } catch (_: Exception) {
                                }
                            }
                            if (shouldWriteMine) {
                                val bytes = buildCompactProfilePacket(me, localTcpPort).toString().toByteArray(Charsets.UTF_8)
                                @Suppress("DEPRECATION")
                                characteristic.value = bytes
                                @Suppress("DEPRECATION")
                                gatt.writeCharacteristic(characteristic)
                            } else {
                                gatt.disconnect()
                            }
                        }

                        override fun onCharacteristicWrite(
                            gatt: BluetoothGatt,
                            characteristic: BluetoothGattCharacteristic,
                            status: Int,
                        ) {
                            gatt.disconnect()
                        }
                    },
                    BluetoothDevice.TRANSPORT_LE,
                )
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendPacketViaBleGatt(device: BluetoothDevice, payload: String): Boolean {
        if (!hasBluetoothConnectPermission()) return false
        val latch = CountDownLatch(1)
        var ok = false
        val bytes = payload.toByteArray(Charsets.UTF_8)

        scope.launch(Dispatchers.Main) {
            try {
                device.connectGatt(
                    appContext,
                    false,
                    object : BluetoothGattCallback() {
                        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                            if (newState == BluetoothProfile.STATE_CONNECTED) {
                                gatt.requestMtu(512)
                            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                                gatt.close()
                                latch.countDown()
                            }
                        }

                        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                            gatt.discoverServices()
                        }

                        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                            val char = gatt.getService(NIM_SERVICE_UUID)?.getCharacteristic(NIM_CHAR_UUID)
                            if (status == BluetoothGatt.GATT_SUCCESS && char != null) {
                                @Suppress("DEPRECATION")
                                char.value = bytes
                                @Suppress("DEPRECATION")
                                gatt.writeCharacteristic(char)
                            } else {
                                gatt.disconnect()
                            }
                        }

                        override fun onCharacteristicWrite(
                            gatt: BluetoothGatt,
                            characteristic: BluetoothGattCharacteristic,
                            status: Int,
                        ) {
                            ok = (status == BluetoothGatt.GATT_SUCCESS)
                            gatt.disconnect()
                        }
                    },
                    BluetoothDevice.TRANSPORT_LE,
                )
            } catch (_: Exception) {
                latch.countDown()
            }
        }
        latch.await(4, TimeUnit.SECONDS)
        return ok
    }

    @SuppressLint("MissingPermission")
    private fun sendBtLine(address: String, line: String): Boolean {
        val adapter = bluetoothAdapter ?: return false
        if (!adapter.isEnabled || !hasBluetoothConnectPermission()) return false
        return try {
            val device = adapter.getRemoteDevice(address)
            val socket = device.createInsecureRfcommSocketToServiceRecord(NIM_SERVICE_UUID)
            socket.connect()
            val writer = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
            writer.write(line)
            writer.newLine()
            writer.flush()
            socket.close()
            true
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleAndRfcomm() {
        advertiseCallback?.let {
            try {
                if (hasBluetoothAdvertisePermission()) bleAdvertiser?.stopAdvertising(it)
            } catch (_: Exception) {
            }
        }
        advertiseCallback = null

        scanCallback?.let {
            try {
                if (hasBluetoothScanPermission()) bleScanner?.stopScan(it)
            } catch (_: Exception) {
            }
        }
        scanCallback = null

        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null

        btAcceptJob?.cancel()
        btAcceptJob = null
        try {
            btServerSocket?.close()
        } catch (_: Exception) {
        }
        btServerSocket = null
    }

    private fun broadcastProfileToKnownPeers(profile: PulseProfile) {
        val fullPacket = buildProfilePacket(profile, localTcpPort).toString()
        val compactPacket = buildCompactProfilePacket(profile, localTcpPort).toString()
        peerTcpEndpoints.values.forEach { (host, port) ->
            sendTcpLine(host, port, fullPacket)
        }
        if (hasBluetoothConnectPermission()) {
            peerBleDevices.values.forEach { dev ->
                sendPacketViaBleGatt(dev, compactPacket)
            }
            peerBtAddresses.values.forEach { addr ->
                sendBtLine(addr, fullPacket)
            }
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

    private fun stripLargeMediaForBle(packet: JSONObject): JSONObject {
        val copy = JSONObject(packet.toString())
        copy.remove("avatarBase64")
        return copy
    }

    private fun hasBluetoothScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun hasBluetoothAdvertisePermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasBluetoothConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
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
        private val NIM_SERVICE_UUID: UUID = UUID.fromString("8e7f2a10-4b3c-4d5e-9f6a-123456789abc")
        private val NIM_CHAR_UUID: UUID = UUID.fromString("8e7f2a11-4b3c-4d5e-9f6a-123456789abc")
        const val PACKET_PROFILE = "profile"

        fun requiredShortRangePermissions(): List<String> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.NEARBY_WIFI_DEVICES,
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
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
