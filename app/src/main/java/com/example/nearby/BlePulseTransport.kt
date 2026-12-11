package com.example.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.PulseProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Bluetooth Low Energy (BLE) Advertising + Scanning + GATT Server/Client transport.
 * Works offline without any Wi-Fi router, hotspot, or pairing dialog.
 *
 * Strictly inactive when Discovery & Ghost Mode are OFF or app is cleared from Recents.
 */
class BlePulseTransport(
    context: Context,
    private val buildCompactProfilePacket: (PulseProfile) -> JSONObject,
    private val buildFullProfilePacket: (PulseProfile) -> JSONObject,
    private val onPacketReceived: (JSONObject, String) -> Unit,
    private val onBleActiveChanged: (Boolean) -> Unit,
    private val onPeerHeartbeat: (String) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattClientMutex = Mutex()

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    @Volatile
    private var currentProfile: PulseProfile? = null

    @Volatile
    private var ghostModeEnabled: Boolean = false

    @Volatile
    private var isAdvertising: Boolean = false

    @Volatile
    private var isScanning: Boolean = false

    @Volatile
    private var advertiser: BluetoothLeAdvertiser? = null

    @Volatile
    private var advertiseCallback: AdvertiseCallback? = null

    @Volatile
    private var scanner: BluetoothLeScanner? = null

    @Volatile
    private var scanCallback: ScanCallback? = null

    @Volatile
    private var gattServer: BluetoothGattServer? = null

    @Volatile
    private var exchangeCharacteristic: BluetoothGattCharacteristic? = null

    private val bleDeviceByUid = ConcurrentHashMap<String, BluetoothDevice>()
    private val deviceByUidTag = ConcurrentHashMap<String, BluetoothDevice>()
    private val uidTagToUid = ConcurrentHashMap<String, String>()
    private val peersWithPhoto = ConcurrentHashMap.newKeySet<String>()
    private val sentPhotoToUid = ConcurrentHashMap.newKeySet<String>()
    private val lastSyncedAddressMs = ConcurrentHashMap<String, Long>()
    private val lastSyncedUidTagMs = ConcurrentHashMap<String, Long>()
    private val lastHeartbeatMs = ConcurrentHashMap<String, Long>()
    private val queuedAddresses = ConcurrentHashMap.newKeySet<String>()

    // Server-side per-device frame assembly & notification pacing
    private val serverRxBuffers = ConcurrentHashMap<String, ByteArrayOutputStream>()
    private val clientMtuByAddress = ConcurrentHashMap<String, Int>()
    private val notifyDeferredByAddress = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val serverSendMutex = Mutex()
    private var scanRefreshJob: Job? = null

    @Volatile
    private var shouldKeepScanning: Boolean = false

    fun isBluetoothEnabled(): Boolean {
        return try {
            bluetoothAdapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun hasBlePermissions(): Boolean {
        return requiredBlePermissions().all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun markPeerHasPhoto(uid: String) {
        if (uid.isNotBlank()) peersWithPhoto.add(uid)
    }

    fun resetSentPhotoCache() {
        sentPhotoToUid.clear()
        lastSyncedAddressMs.clear()
        lastSyncedUidTagMs.clear()
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(profile: PulseProfile, ghostMode: Boolean) {
        currentProfile = profile
        ghostModeEnabled = ghostMode
        val shouldAdvertise = profile.discoverable && !ghostMode
        val shouldScan = shouldAdvertise || ghostMode
        shouldKeepScanning = shouldScan

        if (!shouldScan || !isBluetoothEnabled() || !hasBlePermissions()) {
            stop()
            return
        }

        ensureGattServerStarted()

        if (shouldAdvertise && !isAdvertising) {
            startAdvertising(profile)
        } else if (!shouldAdvertise && isAdvertising) {
            stopAdvertising()
        }

        if (!isScanning) {
            startScanning()
        }

        if (scanRefreshJob?.isActive != true) {
            scanRefreshJob = scope.launch {
                while (shouldKeepScanning && isBluetoothEnabled() && hasBlePermissions()) {
                    delay(14_000L)
                    if (shouldKeepScanning && isBluetoothEnabled() && hasBlePermissions()) {
                        stopScanning()
                        delay(250L)
                        startScanning()
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        shouldKeepScanning = false
        scanRefreshJob?.cancel()
        scanRefreshJob = null
        stopScanning()
        stopAdvertising()
        stopGattServer()
        queuedAddresses.clear()
        lastSyncedAddressMs.clear()
        lastSyncedUidTagMs.clear()
        lastHeartbeatMs.clear()
        peersWithPhoto.clear()
        sentPhotoToUid.clear()
        serverRxBuffers.clear()
        clientMtuByAddress.clear()
        notifyDeferredByAddress.clear()
        onBleActiveChanged(false)
    }

    private fun resolveDeviceForUid(targetUid: String): BluetoothDevice? {
        return bleDeviceByUid[targetUid] ?: deviceByUidTag[uidTagFor(targetUid)]
    }

    suspend fun sendPacketToPeerSync(targetUid: String, packet: JSONObject): Boolean {
        val device = resolveDeviceForUid(targetUid) ?: return false
        if (!isBluetoothEnabled() || !hasBlePermissions()) return false
        val firstTry = exchangeFrameWithDevice(device, packet, waitForReply = false)
        if (firstTry) return true
        delay(350L)
        val freshDevice = resolveDeviceForUid(targetUid) ?: device
        return exchangeFrameWithDevice(freshDevice, packet, waitForReply = false)
    }

    fun sendPacketToPeer(targetUid: String, packet: JSONObject): Boolean {
        val device = resolveDeviceForUid(targetUid) ?: return false
        if (!isBluetoothEnabled() || !hasBlePermissions()) return false
        scope.launch {
            sendPacketToPeerSync(targetUid, packet)
        }
        return true
    }

    fun broadcastProfileToKnownPeers(profile: PulseProfile, forceFullPhoto: Boolean = false) {
        if (!isBluetoothEnabled() || !hasBlePermissions()) return
        val compactPkt = buildCompactProfilePacket(profile)
        val fullPkt = buildFullProfilePacket(profile)
        bleDeviceByUid.entries.toList().forEach { (uid, device) ->
            val needFull = forceFullPhoto || (!profile.avatarBase64.isNullOrBlank() && !sentPhotoToUid.contains(uid))
            val pkt = if (needFull) fullPkt else compactPkt
            scope.launch {
                val ok = exchangeFrameWithDevice(device, pkt, waitForReply = false)
                if (ok && needFull) {
                    sentPhotoToUid.add(uid)
                }
            }
        }
    }

    fun sendGoodbyeToKnownPeers(profile: PulseProfile) {
        if (!isBluetoothEnabled() || !hasBlePermissions()) return
        val devices = (bleDeviceByUid.values + deviceByUidTag.values).distinctBy { it.address }
        if (devices.isEmpty()) return
        val goodbye = buildCompactProfilePacket(profile).apply {
            put("discoverable", false)
        }
        devices.forEach { device ->
            scope.launch {
                exchangeFrameWithDevice(device, goodbye, waitForReply = false)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureGattServerStarted() {
        if (gattServer != null) return
        val mgr = bluetoothManager ?: return
        try {
            val serverCallback = object : BluetoothGattServerCallback() {
                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        serverRxBuffers.remove(device.address)
                        clientMtuByAddress.remove(device.address)
                        notifyDeferredByAddress.remove(device.address)?.complete(false)
                    }
                }

                override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                    clientMtuByAddress[device.address] = mtu
                }

                override fun onDescriptorWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    descriptor: BluetoothGattDescriptor,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?,
                ) {
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                }

                override fun onNotificationSent(device: BluetoothDevice, status: Int) {
                    notifyDeferredByAddress[device.address]?.complete(status == BluetoothGatt.GATT_SUCCESS)
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?,
                ) {
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                    if (characteristic.uuid != NIM_BLE_CHAR_UUID || value == null || value.isEmpty()) return

                    val buf = serverRxBuffers.getOrPut(device.address) { ByteArrayOutputStream() }
                    synchronized(buf) {
                        if (buf.size() + value.size > MAX_BLE_FRAME_BYTES) {
                            buf.reset()
                            return
                        }
                        buf.write(value)
                        val bytes = buf.toByteArray()
                        if (bytes.size < 4) return
                        val expectedLen = ByteBuffer.wrap(bytes, 0, 4).int
                        if (expectedLen <= 0 || expectedLen > MAX_BLE_FRAME_BYTES) {
                            buf.reset()
                            return
                        }
                        if (bytes.size >= 4 + expectedLen) {
                            val jsonStr = String(bytes, 4, expectedLen, Charsets.UTF_8)
                            val remainder = bytes.size - (4 + expectedLen)
                            buf.reset()
                            if (remainder > 0) {
                                buf.write(bytes, 4 + expectedLen, remainder)
                            }
                            handleIncomingServerJson(device, jsonStr)
                        }
                    }
                }
            }

            val server = mgr.openGattServer(appContext, serverCallback) ?: return
            val service = BluetoothGattService(NIM_BLE_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val char = BluetoothGattCharacteristic(
                NIM_BLE_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ or
                    BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            val cccd = BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            )
            char.addDescriptor(cccd)
            service.addCharacteristic(char)
            server.addService(service)
            gattServer = server
            exchangeCharacteristic = char
        } catch (e: Exception) {
            Log.w(TAG, "BLE GATT server start warning: ${e.message}")
        }
    }

    private fun handleIncomingServerJson(device: BluetoothDevice, jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            val type = json.optString("type")
            val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
            val myUid = currentProfile?.userId
            if (senderUid.isNotBlank() && senderUid != myUid) {
                bleDeviceByUid[senderUid] = device
                uidTagToUid[uidTagFor(senderUid)] = senderUid
            }
            if (type == ShortRangeTransportManager.PACKET_PROFILE &&
                json.optString("avatarBase64").isNotBlank() &&
                senderUid.isNotBlank()
            ) {
                peersWithPhoto.add(senderUid)
            }
            if (type != PACKET_PING_PULL && (senderUid.isBlank() || senderUid != myUid)) {
                onBleActiveChanged(true)
                onPacketReceived(json, "BLE")
            }

            val needFull = json.optBoolean("needFull", false) || type == PACKET_PING_PULL
            val peerHasOurPhoto = json.optBoolean("hasMyPhoto", false)
            if (peerHasOurPhoto && senderUid.isNotBlank()) {
                sentPhotoToUid.add(senderUid)
            }
            val me = currentProfile
            if (needFull && me != null && me.discoverable && !ghostModeEnabled) {
                scope.launch {
                    sendServerProfileReplies(device, me, includePhoto = !peerHasOurPhoto)
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "BLE invalid frame ignored: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendServerProfileReplies(
        device: BluetoothDevice,
        me: PulseProfile,
        includePhoto: Boolean = true,
    ) {
        val hasMore = includePhoto && (!me.avatarBase64.isNullOrBlank() || !me.bio.isNullOrBlank() || me.interests.isNotEmpty())
        val compactPkt = buildCompactProfilePacket(me).apply {
            put("more", hasMore)
        }
        sendFramedViaNotification(device, framePacket(compactPkt))
        if (hasMore) {
            delay(80L)
            val fullPkt = buildFullProfilePacket(me).apply {
                put("more", false)
            }
            sendFramedViaNotification(device, framePacket(fullPkt))
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendFramedViaNotification(device: BluetoothDevice, framed: ByteArray) {
        val server = gattServer ?: return
        val char = exchangeCharacteristic ?: return
        if (!isBluetoothEnabled() || !hasBlePermissions()) return

        serverSendMutex.withLock {
            val mtu = (clientMtuByAddress[device.address] ?: 23).coerceIn(23, 512)
            val chunkSize = (mtu - 3).coerceIn(20, 480)
            var offset = 0
            while (offset < framed.size) {
                val end = (offset + chunkSize).coerceAtMost(framed.size)
                val chunk = framed.copyOfRange(offset, end)
                val deferred = CompletableDeferred<Boolean>()
                notifyDeferredByAddress[device.address] = deferred
                val started = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        server.notifyCharacteristicChanged(device, char, false, chunk) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        char.value = chunk
                        @Suppress("DEPRECATION")
                        server.notifyCharacteristicChanged(device, char, false)
                    }
                } catch (_: Exception) {
                    false
                }
                if (!started) {
                    notifyDeferredByAddress.remove(device.address)
                    break
                }
                val ok = withTimeoutOrNull(1_500L) { deferred.await() } ?: false
                notifyDeferredByAddress.remove(device.address)
                if (!ok) break
                offset = end
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopGattServer() {
        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        exchangeCharacteristic = null
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(profile: PulseProfile) {
        val adv = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(NIM_BLE_SERVICE_UUID))
            .build()

        val tagBytes = buildScanResponsePayload(profile)
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(NIM_MANUFACTURER_ID, tagBytes)
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                isAdvertising = true
                onBleActiveChanged(true)
            }

            override fun onStartFailure(errorCode: Int) {
                isAdvertising = false
                Log.w(TAG, "BLE advertise failed: $errorCode")
            }
        }
        advertiseCallback = cb
        try {
            adv.startAdvertising(settings, data, scanResponse, cb)
            isAdvertising = true
        } catch (e: Exception) {
            isAdvertising = false
            Log.w(TAG, "BLE startAdvertising warning: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertising() {
        advertiseCallback?.let { cb ->
            try {
                advertiser?.stopAdvertising(cb)
            } catch (_: Exception) {
            }
        }
        advertiseCallback = null
        isAdvertising = false
    }

    @SuppressLint("MissingPermission")
    private fun startScanning() {
        val sc = bluetoothAdapter?.bluetoothLeScanner ?: return
        scanner = sc
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(NIM_BLE_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { handleScanResult(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                isScanning = false
                Log.w(TAG, "BLE scan failed: $errorCode")
            }
        }
        scanCallback = cb
        try {
            sc.startScan(listOf(filter), settings, cb)
            isScanning = true
            onBleActiveChanged(true)
        } catch (e: Exception) {
            isScanning = false
            Log.w(TAG, "BLE startScan warning: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanning() {
        scanCallback?.let { cb ->
            try {
                scanner?.stopScan(cb)
            } catch (_: Exception) {
            }
        }
        scanCallback = null
        isScanning = false
    }

    private fun handleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address ?: return
        val mfgBytes = result.scanRecord?.getManufacturerSpecificData(NIM_MANUFACTURER_ID)
        val uidTag = if (mfgBytes != null && mfgBytes.size >= 8) {
            mfgBytes.copyOfRange(0, 8).joinToString("") { "%02x".format(it) }
        } else {
            ""
        }

        val myTag = currentProfile?.userId?.let { uidTagFor(it) }
        if (uidTag.isNotBlank() && uidTag == myTag) return

        if (uidTag.isNotBlank()) {
            deviceByUidTag[uidTag] = device
        }
        val knownUid = uidTagToUid[uidTag]
        if (knownUid != null) {
            bleDeviceByUid[knownUid] = device
            val prevHb = lastHeartbeatMs[knownUid] ?: 0L
            if (System.currentTimeMillis() - prevHb >= 8_000L) {
                lastHeartbeatMs[knownUid] = System.currentTimeMillis()
                onPeerHeartbeat(knownUid)
            }
        }

        val now = System.currentTimeMillis()
        val lastAddrSync = lastSyncedAddressMs[address] ?: 0L
        val lastTagSync = if (uidTag.isNotBlank()) lastSyncedUidTagMs[uidTag] ?: 0L else 0L
        val hasPhoto = knownUid != null && peersWithPhoto.contains(knownUid)
        val cooldownMs = if (hasPhoto) 20_000L else 6_000L
        if (now - lastAddrSync < cooldownMs || (uidTag.isNotBlank() && now - lastTagSync < cooldownMs)) {
            return
        }
        if (!queuedAddresses.add(address)) return

        scope.launch {
            try {
                val me = currentProfile ?: return@launch
                if (!((me.discoverable && !ghostModeEnabled) || ghostModeEnabled)) return@launch
                val pkt = if (me.discoverable && !ghostModeEnabled) {
                    buildCompactProfilePacket(me).apply {
                        put("needFull", true)
                        if (hasPhoto) put("hasMyPhoto", true)
                    }
                } else {
                    JSONObject().apply {
                        put("type", PACKET_PING_PULL)
                        put("needFull", true)
                        if (hasPhoto) put("hasMyPhoto", true)
                    }
                }
                lastSyncedAddressMs[address] = System.currentTimeMillis()
                if (uidTag.isNotBlank()) {
                    lastSyncedUidTagMs[uidTag] = System.currentTimeMillis()
                }
                val received = exchangeFrameWithDevice(device, pkt, waitForReply = true)
                if (!received) {
                    lastSyncedAddressMs.remove(address)
                    if (uidTag.isNotBlank()) {
                        lastSyncedUidTagMs.remove(uidTag)
                    }
                } else if (me.discoverable && !ghostModeEnabled) {
                    val targetUid = uidTagToUid[uidTag]
                    val alreadySentPhoto = targetUid != null && sentPhotoToUid.contains(targetUid)
                    if (!alreadySentPhoto && (!me.avatarBase64.isNullOrBlank() || !me.bio.isNullOrBlank() || me.interests.isNotEmpty())) {
                        val pushed = exchangeFrameWithDevice(device, buildFullProfilePacket(me), waitForReply = false)
                        if (pushed && targetUid != null) {
                            sentPhotoToUid.add(targetUid)
                        }
                    }
                }
            } finally {
                queuedAddresses.remove(address)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun exchangeFrameWithDevice(
        device: BluetoothDevice,
        packet: JSONObject,
        waitForReply: Boolean,
    ): Boolean {
        if (!isBluetoothEnabled() || !hasBlePermissions()) return false
        return gattClientMutex.withLock {
            var gatt: BluetoothGatt? = null
            try {
                val connectedDeferred = CompletableDeferred<Boolean>()
                val mtuDeferred = CompletableDeferred<Int>()
                val servicesDeferred = CompletableDeferred<Boolean>()
                val cccdDeferred = CompletableDeferred<Boolean>()
                var writeDeferred: CompletableDeferred<Boolean>? = null
                val replyDoneDeferred = CompletableDeferred<Boolean>()
                val rxBuffer = ByteArrayOutputStream()
                var replyCount = 0
                var negotiatedMtu = 23

                val callback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                            connectedDeferred.complete(true)
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            connectedDeferred.complete(false)
                            servicesDeferred.complete(false)
                            cccdDeferred.complete(false)
                            writeDeferred?.complete(false)
                            replyDoneDeferred.complete(replyCount > 0)
                        }
                    }

                    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                        mtuDeferred.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
                    }

                    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                        servicesDeferred.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    override fun onDescriptorWrite(
                        g: BluetoothGatt,
                        descriptor: BluetoothGattDescriptor,
                        status: Int,
                    ) {
                        cccdDeferred.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    override fun onCharacteristicWrite(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int,
                    ) {
                        writeDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicChanged(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                    ) {
                        @Suppress("DEPRECATION")
                        val bytes = characteristic.value ?: return
                        consumeClientChunk(bytes)
                    }

                    override fun onCharacteristicChanged(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray,
                    ) {
                        consumeClientChunk(value)
                    }

                    private fun consumeClientChunk(chunk: ByteArray) {
                        if (chunk.isEmpty()) return
                        synchronized(rxBuffer) {
                            if (rxBuffer.size() + chunk.size > MAX_BLE_FRAME_BYTES) {
                                rxBuffer.reset()
                                return
                            }
                            rxBuffer.write(chunk)
                            val all = rxBuffer.toByteArray()
                            while (true) {
                                val current = rxBuffer.toByteArray()
                                if (current.size < 4) break
                                val expectedLen = ByteBuffer.wrap(current, 0, 4).int
                                if (expectedLen <= 0 || expectedLen > MAX_BLE_FRAME_BYTES) {
                                    rxBuffer.reset()
                                    break
                                }
                                if (current.size < 4 + expectedLen) break
                                val jsonStr = String(current, 4, expectedLen, Charsets.UTF_8)
                                val rem = current.size - (4 + expectedLen)
                                rxBuffer.reset()
                                if (rem > 0) rxBuffer.write(current, 4 + expectedLen, rem)
                                handleClientReplyJson(device, jsonStr)
                                replyCount++
                                if (isTerminalReply(jsonStr)) {
                                    replyDoneDeferred.complete(true)
                                }
                            }
                            if (all.isEmpty()) return
                        }
                    }
                }

                gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    device.connectGatt(appContext, false, callback)
                }
                if (gatt == null) return@withLock false

                val connected = withTimeoutOrNull(5_000L) { connectedDeferred.await() } ?: false
                if (!connected) return@withLock false

                negotiatedMtu = (withTimeoutOrNull(1_800L) {
                    if (gatt.requestMtu(512)) mtuDeferred.await() else 23
                } ?: 23).coerceIn(23, 512)

                val discovered = withTimeoutOrNull(4_000L) {
                    if (gatt.discoverServices()) servicesDeferred.await() else false
                } ?: false
                if (!discovered) return@withLock false

                val char = gatt.getService(NIM_BLE_SERVICE_UUID)?.getCharacteristic(NIM_BLE_CHAR_UUID)
                    ?: return@withLock false

                if (waitForReply) {
                    gatt.setCharacteristicNotification(char, true)
                    val cccd = char.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        val descStarted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(cccd)
                        }
                        if (descStarted) {
                            withTimeoutOrNull(2_000L) { cccdDeferred.await() }
                        }
                    }
                }

                val framed = framePacket(packet)
                val chunkSize = (negotiatedMtu - 3).coerceIn(20, 480)
                var offset = 0
                var allWritten = true
                while (offset < framed.size) {
                    val end = (offset + chunkSize).coerceAtMost(framed.size)
                    val chunk = framed.copyOfRange(offset, end)
                    val wd = CompletableDeferred<Boolean>()
                    writeDeferred = wd
                    val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(char, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        @Suppress("DEPRECATION")
                        char.value = chunk
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(char)
                    }
                    if (!started) {
                        allWritten = false
                        break
                    }
                    val ok = withTimeoutOrNull(2_500L) { wd.await() } ?: false
                    if (!ok) {
                        allWritten = false
                        break
                    }
                    offset = end
                }
                if (!allWritten) return@withLock false

                if (waitForReply) {
                    // Allow up to 15s for compact + full avatar notification transfer over BLE
                    withTimeoutOrNull(15_000L) { replyDoneDeferred.await() }
                    delay(250L)
                }
                true
            } catch (e: Exception) {
                Log.d(TAG, "BLE GATT exchange ignored: ${e.message}")
                false
            } finally {
                try {
                    gatt?.disconnect()
                } catch (_: Exception) {
                }
                try {
                    gatt?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleClientReplyJson(device: BluetoothDevice, jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            val senderUid = json.optString("userId").ifBlank { json.optString("senderId") }
            if (senderUid.isBlank() || senderUid == currentProfile?.userId) return
            bleDeviceByUid[senderUid] = device
            uidTagToUid[uidTagFor(senderUid)] = senderUid
            if (json.optString("type") == ShortRangeTransportManager.PACKET_PROFILE &&
                json.optString("avatarBase64").isNotBlank()
            ) {
                peersWithPhoto.add(senderUid)
            }
            onBleActiveChanged(true)
            onPacketReceived(json, "BLE")
        } catch (_: Exception) {
        }
    }

    private fun isTerminalReply(jsonStr: String): Boolean {
        return try {
            val json = JSONObject(jsonStr)
            if (json.has("more")) {
                !json.optBoolean("more", false)
            } else {
                json.optString("avatarBase64").isNotBlank()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun framePacket(packet: JSONObject): ByteArray {
        val payload = packet.toString().toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(4 + payload.size)
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    private fun buildScanResponsePayload(profile: PulseProfile): ByteArray {
        val tagHex = uidTagFor(profile.userId)
        val tagBytes = ByteArray(8) { i ->
            tagHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val nickBytes = profile.nickname.trim().toByteArray(Charsets.UTF_8)
            .let { if (it.size > 14) it.copyOfRange(0, 14) else it }
        return tagBytes + nickBytes
    }

    private fun uidTagFor(uid: String): String {
        val hash = uid.hashCode().toLong() and 0xFFFFFFFFL
        val clean = uid.replace("nim_", "").replace("-", "")
        val hexPart = clean.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            .padEnd(8, '0')
            .take(8)
        return "%08x%s".format(hash, hexPart).take(16)
    }

    companion object {
        private const val TAG = "BlePulseTransport"
        private const val PACKET_PING_PULL = "ping_pull"
        private const val NIM_MANUFACTURER_ID = 0x4E49
        private const val MAX_BLE_FRAME_BYTES = 262_144

        private val NIM_BLE_SERVICE_UUID: UUID = UUID.fromString("7e5a0001-6e69-4d70-756c-736530303031")
        private val NIM_BLE_CHAR_UUID: UUID = UUID.fromString("7e5a0002-6e69-4d70-756c-736530303031")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun requiredBlePermissions(): List<String> {
            return when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
                else -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
    }
}
