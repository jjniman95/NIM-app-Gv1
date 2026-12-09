package com.example.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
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
import android.net.wifi.p2p.WifiP2pManager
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ShortRangeStatus(
    val isScanning: Boolean = false,
    val wifiNsdActive: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val bleActive: Boolean = false,
    val bluetoothRfcommActive: Boolean = false,
    val nfcSupported: Boolean = false,
    val nfcEnabled: Boolean = false,
    val missingPermissions: List<String> = emptyList(),
)

/**
 * Offline short-range peer transport combining:
 * 1) Wi-Fi NSD (_nima._tcp.) + Wi-Fi Direct peer discovery + local TCP socket exchange
 * 2) Bluetooth Low Energy (BLE) advertising/scanning + Insecure RFCOMM peer sockets
 * 3) NFC HCE / ISO-DEP tap-to-discover exchange
 */
class ShortRangeTransportManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(ShortRangeStatus())
    val status: StateFlow<ShortRangeStatus> = _status.asStateFlow()

    @Volatile
    private var myProfile: PulseProfile? = null

    @Volatile
    private var packetListener: ((JSONObject, String) -> Unit)? = null

    private val peerTcpEndpoints = ConcurrentHashMap<String, Pair<InetAddress, Int>>()
    private val peerBtAddresses = ConcurrentHashMap<String, String>()
    private val recentBleConnectMs = ConcurrentHashMap<String, Long>()
    private val nsdResolveInFlight = ConcurrentHashMap.newKeySet<String>()

    // Wi-Fi NSD & TCP server
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var serverSocket: ServerSocket? = null
    private var tcpAcceptJob: Job? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var localTcpPort: Int = 0
    private var registeredServiceName: String? = null

    // Wi-Fi Direct
    private val wifiP2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var wifiP2pChannel: WifiP2pManager.Channel? = null
    private var wifiP2pReceiver: BroadcastReceiver? = null
    private var wifiP2pJob: Job? = null

    // Bluetooth / BLE
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter
    private var bleAdvertiser: BluetoothLeAdvertiser? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null
    private var btServerSocket: BluetoothServerSocket? = null
    private var btAcceptJob: Job? = null

    // Broadcast heartbeat for nearby peers
    private var syncLoopJob: Job? = null

    init {
        refreshRadioAvailability()
    }

    fun setPacketListener(listener: (JSONObject, String) -> Unit) {
        packetListener = listener
    }

    fun updateMyProfile(profile: PulseProfile?) {
        myProfile = profile
        if (profile != null) {
            NimaNfcPayloadStore.updateProfilePayload(
                context = appContext,
                userId = profile.userId,
                nickname = profile.nickname,
                age = profile.age,
                gender = profile.gender,
                vibeZone = profile.vibeZone,
                discoverable = profile.discoverable,
                hiddenFromUids = profile.hiddenFromUids,
            )
        }
        val active = profile?.discoverable == true
        if (active) {
            start(profile!!)
        } else {
            stop()
            // Still notify already-known peers when we go offline or hide from someone
            if (profile != null) {
                scope.launch { broadcastProfileToKnownPeers(profile) }
            }
        }
    }

    fun refreshRadioAvailability() {
        val nfcAdapter = try {
            NfcAdapter.getDefaultAdapter(appContext)
        } catch (_: Exception) {
            null
        }
        _status.value = _status.value.copy(
            nfcSupported = nfcAdapter != null,
            nfcEnabled = nfcAdapter?.isEnabled == true,
            missingPermissions = missingShortRangePermissions(appContext),
        )
    }

    @Synchronized
    fun start(profile: PulseProfile) {
        myProfile = profile
        refreshRadioAvailability()
        if (!profile.discoverable) {
            stop()
            return
        }

        _status.value = _status.value.copy(isScanning = true)
        startTcpServerAndNsd(profile)
        startWifiDirectDiscovery()
        startBleAndRfcomm(profile)

        if (syncLoopJob?.isActive != true) {
            syncLoopJob = scope.launch {
                while (isActive && myProfile?.discoverable == true) {
                    myProfile?.let { broadcastProfileToKnownPeers(it) }
                    delay(12_000L)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        syncLoopJob?.cancel()
        syncLoopJob = null
        stopTcpServerAndNsd()
        stopWifiDirectDiscovery()
        stopBleAndRfcomm()
        _status.value = _status.value.copy(
            isScanning = false,
            wifiNsdActive = false,
            wifiDirectActive = false,
            bleActive = false,
            bluetoothRfcommActive = false,
        )
    }

    fun sendPacketToPeer(targetUid: String, packet: JSONObject) {
        scope.launch {
            val payload = packet.toString()
            var delivered = false

            val tcpTarget = peerTcpEndpoints[targetUid]
            if (tcpTarget != null) {
                delivered = sendTcpLine(tcpTarget.first, tcpTarget.second, payload)
            }

            if (!delivered) {
                val btAddr = peerBtAddresses[targetUid]
                if (btAddr != null && hasBluetoothConnectPermission()) {
                    delivered = sendBtLine(btAddr, payload)
                }
            }
            if (!delivered) {
                Log.d(TAG, "Peer $targetUid not currently reachable via Wi-Fi/BT; stored locally.")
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

    private fun startTcpServerAndNsd(profile: PulseProfile) {
        if (nsdManager == null) return
        if (serverSocket == null || serverSocket?.isClosed == true) {
            try {
                val socket = ServerSocket(0)
                serverSocket = socket
                localTcpPort = socket.localPort
                tcpAcceptJob = scope.launch {
                    while (isActive && !socket.isClosed) {
                        try {
                            val client = socket.accept()
                            launch {
                                handleIncomingTcpClient(client)
                            }
                        } catch (_: Exception) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not bind local Wi-Fi TCP socket: ${e.message}")
                return
            }
        }

        if (registrationListener == null && localTcpPort > 0) {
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
                    _status.value = _status.value.copy(wifiNsdActive = false)
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    _status.value = _status.value.copy(wifiNsdActive = false)
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            registrationListener = regListener
            try {
                nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
            } catch (e: Exception) {
                Log.w(TAG, "NSD register failed: ${e.message}")
            }
        }

        if (discoveryListener == null) {
            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _status.value = _status.value.copy(wifiNsdActive = true)
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (service.serviceType != NSD_SERVICE_TYPE) return
                    if (service.serviceName == registeredServiceName) return
                    if (!nsdResolveInFlight.add(service.serviceName)) return
                    resolveNsdService(service)
                }

                override fun onServiceLost(service: NsdServiceInfo) = Unit

                override fun onDiscoveryStopped(serviceType: String) {
                    _status.value = _status.value.copy(wifiNsdActive = false)
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    _status.value = _status.value.copy(wifiNsdActive = false)
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            discoveryListener = discListener
            try {
                nsdManager.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
            } catch (e: Exception) {
                Log.w(TAG, "NSD discover failed: ${e.message}")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(service: NsdServiceInfo) {
        try {
            nsdManager?.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    nsdResolveInFlight.remove(serviceInfo.serviceName)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    nsdResolveInFlight.remove(serviceInfo.serviceName)
                    val host = serviceInfo.host ?: return
                    val port = serviceInfo.port
                    if (port <= 0) return
                    scope.launch {
                        val me = myProfile ?: return@launch
                        val packet = buildProfilePacket(me, localTcpPort).toString()
                        sendTcpLine(host, port, packet)
                    }
                }
            })
        } catch (_: Exception) {
            nsdResolveInFlight.remove(service.serviceName)
        }
    }

    private fun stopTcpServerAndNsd() {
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

        tcpAcceptJob?.cancel()
        tcpAcceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        localTcpPort = 0
        nsdResolveInFlight.clear()
    }

    private fun handleIncomingTcpClient(client: Socket) {
        try {
            client.soTimeout = 5000
            val remoteAddress = client.inetAddress
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val line = reader.readLine()
            if (!line.isNullOrBlank()) {
                val json = JSONObject(line)
                val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
                val replyPort = json.optInt("tcpPort", 0)
                if (senderUid.isNotBlank() && replyPort > 0 && remoteAddress != null) {
                    peerTcpEndpoints[senderUid] = Pair(remoteAddress, replyPort)
                }
                packetListener?.invoke(json, "WIFI")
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

    @SuppressLint("MissingPermission")
    private fun startWifiDirectDiscovery() {
        val manager = wifiP2pManager ?: return
        if (!hasWifiDirectPermission()) return

        try {
            if (wifiP2pChannel == null) {
                wifiP2pChannel = manager.initialize(appContext, Looper.getMainLooper(), null)
            }
            if (wifiP2pReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION && hasWifiDirectPermission()) {
                            wifiP2pChannel?.let { ch ->
                                try {
                                    manager.requestPeers(ch) { peers ->
                                        val count = peers?.deviceList?.size ?: 0
                                        if (count > 0) {
                                            Log.d(TAG, "Wi-Fi Direct discovered $count peer devices.")
                                        }
                                    }
                                } catch (_: SecurityException) {
                                }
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
            if (wifiP2pJob?.isActive != true) {
                wifiP2pJob = scope.launch {
                    while (isActive && myProfile?.discoverable == true && hasWifiDirectPermission()) {
                        val channel = wifiP2pChannel ?: break
                        try {
                            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    _status.value = _status.value.copy(wifiDirectActive = true)
                                }

                                override fun onFailure(reason: Int) {
                                    _status.value = _status.value.copy(wifiDirectActive = false)
                                }
                            })
                        } catch (_: SecurityException) {
                            _status.value = _status.value.copy(wifiDirectActive = false)
                            break
                        }
                        delay(20_000L)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct init warning: ${e.message}")
        }
    }

    private fun stopWifiDirectDiscovery() {
        wifiP2pJob?.cancel()
        wifiP2pJob = null
        wifiP2pReceiver?.let {
            try {
                appContext.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        wifiP2pReceiver = null
        try {
            wifiP2pChannel?.let { wifiP2pManager?.stopPeerDiscovery(it, null) }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleAndRfcomm(profile: PulseProfile) {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        // 1. Insecure RFCOMM Server (direct peer-to-peer profile & chat exchange without pairing dialog)
        if (hasBluetoothConnectPermission() && btAcceptJob?.isActive != true) {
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
                                    myProfile?.let { me ->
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
                Log.w(TAG, "BT RFCOMM listen failed: ${e.message}")
            }
        }

        // 2. BLE Advertiser
        if (hasBluetoothAdvertisePermission() && advertiseCallback == null) {
            try {
                val advertiser = adapter.bluetoothLeAdvertiser
                bleAdvertiser = advertiser
                if (advertiser != null) {
                    val settings = AdvertiseSettings.Builder()
                        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                        .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                        .setConnectable(false)
                        .build()
                    val data = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .addServiceUuid(ParcelUuid(NIM_SERVICE_UUID))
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
                    advertiser.startAdvertising(settings, data, cb)
                }
            } catch (e: Exception) {
                Log.w(TAG, "BLE advertise error: ${e.message}")
            }
        }

        // 3. BLE Scanner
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
                Log.w(TAG, "BLE scan error: ${e.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun onBleDeviceDiscovered(device: BluetoothDevice) {
        if (!hasBluetoothConnectPermission()) return
        val addr = device.address ?: return
        val now = System.currentTimeMillis()
        val prev = recentBleConnectMs[addr] ?: 0L
        if (now - prev < 15_000L) return
        recentBleConnectMs[addr] = now

        scope.launch {
            val me = myProfile ?: return@launch
            try {
                val socket = device.createInsecureRfcommSocketToServiceRecord(NIM_SERVICE_UUID)
                socket.connect()
                val writer = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
                writer.write(buildProfilePacket(me, localTcpPort).toString())
                writer.newLine()
                writer.flush()

                val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                val reply = reader.readLine()
                if (!reply.isNullOrBlank()) {
                    val json = JSONObject(reply)
                    val peerUid = json.optString("userId")
                    if (peerUid.isNotBlank()) {
                        peerBtAddresses[peerUid] = addr
                    }
                    packetListener?.invoke(json, "BLUETOOTH")
                }
                socket.close()
            } catch (_: Exception) {
                // Device may be momentarily busy; will retry on next scan cycle
            }
        }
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

        btAcceptJob?.cancel()
        btAcceptJob = null
        try {
            btServerSocket?.close()
        } catch (_: Exception) {
        }
        btServerSocket = null
    }

    private fun broadcastProfileToKnownPeers(profile: PulseProfile) {
        val packet = buildProfilePacket(profile, localTcpPort).toString()
        peerTcpEndpoints.values.forEach { (host, port) ->
            sendTcpLine(host, port, packet)
        }
        if (hasBluetoothConnectPermission()) {
            peerBtAddresses.values.forEach { addr ->
                sendBtLine(addr, packet)
            }
        }
    }

    private fun buildProfilePacket(profile: PulseProfile, tcpPort: Int): JSONObject =
        JSONObject().apply {
            put("type", PACKET_PROFILE)
            put("userId", profile.userId)
            put("nickname", profile.nickname)
            if (!profile.bio.isNullOrBlank()) put("bio", profile.bio)
            if (profile.age != null) put("age", profile.age)
            if (!profile.gender.isNullOrBlank()) put("gender", profile.gender)
            put("interests", JSONArray(profile.interests))
            put("avatarPreset", profile.avatarPreset)
            if (!profile.avatarBase64.isNullOrBlank()) put("avatarBase64", profile.avatarBase64)
            if (!profile.vibeZone.isNullOrBlank()) put("vibeZone", profile.vibeZone)
            put("discoverable", profile.discoverable)
            put("hiddenFromUids", JSONArray(profile.hiddenFromUids))
            if (tcpPort > 0) put("tcpPort", tcpPort)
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
        private val NIM_SERVICE_UUID: UUID = UUID.fromString("8e7f2a10-4b3c-4d5e-9f6a-123456789abc")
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
