package com.example.nearby

import android.content.Context
import android.util.Log
import com.example.model.PulseProfile
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.coroutines.resume

data class NearbyEndpointMeta(
    val userId: String,
    val visible: Boolean,
    val nickname: String,
)

/**
 * Pure protocol helpers for Google Nearby Connections endpoint metadata, race-free connection
 * arbitration, and safe <=32KB Payload.BYTES chunking.
 */
object NearbyMeshProtocol {
    const val SERVICE_ID = "com.aistudio.nima.kpvrmx.mesh"
    private const val ENDPOINT_PREFIX = "NIM1"
    const val MAX_SINGLE_BYTES_PAYLOAD = 26_000
    const val MAX_TEXT_CHUNK_CHARS = 6_000
    private const val CHUNK_TIMEOUT_MS = 30_000L

    fun encodeEndpointName(userId: String, visible: Boolean, nickname: String): String {
        val cleanUid = userId.replace("|", "_").trim()
        val cleanNick = nickname.replace("|", " ").trim().ifBlank { "Pulse" }.take(16)
        return "$ENDPOINT_PREFIX|$cleanUid|${if (visible) "1" else "0"}|$cleanNick"
    }

    fun parseEndpointName(raw: String?): NearbyEndpointMeta? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split("|", limit = 4)
        if (parts.size < 4 || parts[0] != ENDPOINT_PREFIX) return null
        val uid = parts[1].trim()
        if (uid.isBlank()) return null
        val visible = parts[2] == "1"
        val nick = parts[3].trim().ifBlank { "Pulse" }
        return NearbyEndpointMeta(userId = uid, visible = visible, nickname = nick)
    }

    /**
     * Prevents dual-simultaneous requestConnection collisions between two visible devices:
     * - Ghost scanners always initiate toward visible advertisers (since ghosts do not advertise).
     * - Between two visible devices, the lexicographically smaller userId initiates immediately.
     * - The larger userId acts as fallback initiator only after [fallbackDelayMs] if uninitiated.
     */
    fun shouldInitiateConnection(
        myUid: String,
        iAmVisible: Boolean,
        remoteUid: String,
        remoteVisible: Boolean,
        elapsedSinceDiscoveredMs: Long,
        fallbackDelayMs: Long = 2_200L,
    ): Boolean {
        if (myUid.isBlank() || remoteUid.isBlank() || myUid == remoteUid) return false
        if (!iAmVisible && remoteVisible) return true
        if (iAmVisible && !remoteVisible) return false
        return if (myUid < remoteUid) {
            true
        } else {
            elapsedSinceDiscoveredMs >= fallbackDelayMs
        }
    }

    fun extractTransmitterUid(json: JSONObject): String =
        json.optString("fromUid")
            .ifBlank { json.optString("userId") }
            .ifBlank { json.optString("responderId") }
            .ifBlank { json.optString("seenByUid") }
            .ifBlank { json.optString("uid") }
            .ifBlank { json.optString("senderId") }

    fun encodeJsonWirePayloads(jsonString: String): List<ByteArray> {
        val rawBytes = jsonString.toByteArray(Charsets.UTF_8)
        if (rawBytes.size <= MAX_SINGLE_BYTES_PAYLOAD) {
            return listOf(rawBytes)
        }
        val chunks = splitWithoutBreakingSurrogates(jsonString, MAX_TEXT_CHUNK_CHARS)
        val total = chunks.size
        val chunkId = UUID.randomUUID().toString().replace("-", "").take(12)
        return chunks.mapIndexed { idx, part ->
            JSONObject().apply {
                put("_ncChunk", true)
                put("id", chunkId)
                put("idx", idx)
                put("tot", total)
                put("d", part)
            }.toString().toByteArray(Charsets.UTF_8)
        }
    }

    private fun splitWithoutBreakingSurrogates(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            var end = (i + maxChars).coerceAtMost(text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) {
                end = (end - 1).coerceAtLeast(i + 1)
            }
            out.add(text.substring(i, end))
            i = end
        }
        return out
    }

    class ChunkReassembler {
        private data class PendingChunks(
            val total: Int,
            val createdAtMs: Long,
            val parts: MutableMap<Int, String> = mutableMapOf(),
        )

        private val pending = ConcurrentHashMap<String, PendingChunks>()

        @Synchronized
        fun consume(sourceKey: String, json: JSONObject, nowMs: Long = System.currentTimeMillis()): JSONObject? {
            if (!json.optBoolean("_ncChunk", false)) return json
            val id = json.optString("id")
            val idx = json.optInt("idx", -1)
            val tot = json.optInt("tot", 0)
            val data = json.optString("d", "")
            if (id.isBlank() || idx < 0 || tot <= 0 || idx >= tot) return null

            // Evict expired incomplete assemblies
            val iter = pending.entries.iterator()
            while (iter.hasNext()) {
                if (nowMs - iter.next().value.createdAtMs > CHUNK_TIMEOUT_MS) {
                    iter.remove()
                }
            }

            val fullKey = "$sourceKey:$id"
            val entry = pending.getOrPut(fullKey) { PendingChunks(total = tot, createdAtMs = nowMs) }
            if (entry.total != tot) {
                pending.remove(fullKey)
                return null
            }
            entry.parts[idx] = data
            if (entry.parts.size < tot) return null

            pending.remove(fullKey)
            val fullText = buildString {
                for (i in 0 until tot) {
                    val piece = entry.parts[i] ?: return null
                    append(piece)
                }
            }
            return try {
                JSONObject(fullText)
            } catch (_: Exception) {
                null
            }
        }

        @Synchronized
        fun clear() {
            pending.clear()
        }
    }
}

/**
 * Primary offline P2P mesh transport powered by Google Nearby Connections (Strategy.P2P_CLUSTER).
 * Coordinates Bluetooth (BLE + Classic) and Wi-Fi Direct/Hotspot automatically with zero router.
 */
class NearbyConnectionsTransport(
    context: Context,
    private val buildFullProfilePacket: (PulseProfile) -> JSONObject,
    private val buildCompactProfilePacket: (PulseProfile) -> JSONObject,
    private val buildPingPullPacket: (PulseProfile) -> JSONObject,
    private val onPacketReceived: (JSONObject, String) -> Unit,
    private val onActiveChanged: (Boolean) -> Unit,
    private val onPeerConnected: (String) -> Unit,
    private val onPeerHeartbeat: (String) -> Unit,
) {
    private data class DiscoveredPeer(
        val endpointId: String,
        val meta: NearbyEndpointMeta,
        val foundAtMs: Long,
        var lastAttemptMs: Long = 0L,
    )

    private val appContext = context.applicationContext
    private val connectionsClient: ConnectionsClient by lazy {
        Nearby.getConnectionsClient(appContext)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reassembler = NearbyMeshProtocol.ChunkReassembler()

    @Volatile
    private var currentProfile: PulseProfile? = null

    @Volatile
    private var currentGhostMode: Boolean = false

    @Volatile
    private var isAdvertising: Boolean = false

    @Volatile
    private var isDiscovering: Boolean = false

    @Volatile
    private var advertisedEndpointName: String? = null

    @Volatile
    private var activeFlag: Boolean = false

    private val discoveredEndpoints = ConcurrentHashMap<String, DiscoveredPeer>()
    private val endpointToMeta = ConcurrentHashMap<String, NearbyEndpointMeta>()
    private val connectedEndpoints = ConcurrentHashMap<String, String>() // endpointId -> userId
    private val uidToEndpoint = ConcurrentHashMap<String, String>() // userId -> endpointId
    private val inFlightConnectEndpoints = CopyOnWriteArraySet<String>()
    private val pendingConnectionUids = CopyOnWriteArraySet<String>()
    private val sentFullSignatureByEndpoint = ConcurrentHashMap<String, String>()
    private val peersWithFullProfile = CopyOnWriteArraySet<String>()

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val rawBytes = payload.asBytes() ?: return
            val text = try {
                String(rawBytes, Charsets.UTF_8)
            } catch (_: Exception) {
                return
            }
            val parsed = try {
                JSONObject(text)
            } catch (_: Exception) {
                return
            }
            val completeJson = reassembler.consume(endpointId, parsed) ?: return
            handleDecodedJson(endpointId, completeJson)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            val me = currentProfile
            val meta = NearbyMeshProtocol.parseEndpointName(connectionInfo.endpointName)
            val shouldRun = me != null && ((me.discoverable && !currentGhostMode) || currentGhostMode)
            if (!shouldRun || meta == null || meta.userId == me?.userId) {
                try {
                    connectionsClient.rejectConnection(endpointId)
                } catch (_: Exception) {
                }
                return
            }
            endpointToMeta[endpointId] = meta
            pendingConnectionUids.add(meta.userId)
            try {
                connectionsClient.acceptConnection(endpointId, payloadCallback)
                    .addOnFailureListener { err ->
                        Log.w(TAG, "acceptConnection($endpointId) failed: ${err.message}")
                        pendingConnectionUids.remove(meta.userId)
                        inFlightConnectEndpoints.remove(endpointId)
                    }
            } catch (e: Exception) {
                pendingConnectionUids.remove(meta.userId)
                inFlightConnectEndpoints.remove(endpointId)
                Log.w(TAG, "acceptConnection threw: ${e.message}")
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            inFlightConnectEndpoints.remove(endpointId)
            val meta = endpointToMeta[endpointId] ?: discoveredEndpoints[endpointId]?.meta
            val statusCode = result.status.statusCode

            if (result.status.isSuccess || statusCode == ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) {
                if (meta != null) {
                    pendingConnectionUids.remove(meta.userId)
                    markEndpointConnected(endpointId, meta.userId)
                }
            } else {
                if (meta != null) {
                    pendingConnectionUids.remove(meta.userId)
                }
                discoveredEndpoints[endpointId]?.lastAttemptMs = System.currentTimeMillis()
                Log.w(TAG, "Connection to $endpointId failed status=$statusCode (${result.status.statusMessage})")
            }
        }

        override fun onDisconnected(endpointId: String) {
            inFlightConnectEndpoints.remove(endpointId)
            sentFullSignatureByEndpoint.remove(endpointId)
            val removedUid = connectedEndpoints.remove(endpointId)
            if (removedUid != null) {
                pendingConnectionUids.remove(removedUid)
                uidToEndpoint.remove(removedUid, endpointId)
            }
            updateActiveState()
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId != NearbyMeshProtocol.SERVICE_ID) return
            val me = currentProfile ?: return
            val meta = NearbyMeshProtocol.parseEndpointName(info.endpointName) ?: return
            if (meta.userId == me.userId) return

            val now = System.currentTimeMillis()
            endpointToMeta[endpointId] = meta
            discoveredEndpoints[endpointId] = DiscoveredPeer(
                endpointId = endpointId,
                meta = meta,
                foundAtMs = discoveredEndpoints[endpointId]?.foundAtMs ?: now,
                lastAttemptMs = discoveredEndpoints[endpointId]?.lastAttemptMs ?: 0L,
            )

            // Emit an instant Radar preview dot immediately while connection & photo sync run
            if (meta.visible && !connectedEndpoints.containsKey(endpointId)) {
                onPacketReceived(
                    JSONObject().apply {
                        put("type", ShortRangeTransportManager.PACKET_PROFILE)
                        put("fromUid", meta.userId)
                        put("userId", meta.userId)
                        put("nickname", meta.nickname)
                        put("discoverable", true)
                        put("isPreview", true)
                    },
                    "NEARBY_PREVIEW",
                )
            }

            maybeInitiateConnection(endpointId)
        }

        override fun onEndpointLost(endpointId: String) {
            discoveredEndpoints.remove(endpointId)
        }
    }

    @Synchronized
    fun start(profile: PulseProfile, ghostMode: Boolean) {
        val prevProfile = currentProfile
        val prevVisible = prevProfile?.discoverable == true && !currentGhostMode
        currentProfile = profile
        currentGhostMode = ghostMode

        val shouldAdvertise = profile.discoverable && !ghostMode
        val shouldDiscover = shouldAdvertise || ghostMode
        if (!shouldDiscover) {
            stop()
            return
        }

        val desiredEndpointName = NearbyMeshProtocol.encodeEndpointName(
            userId = profile.userId,
            visible = shouldAdvertise,
            nickname = profile.nickname,
        )

        if (!shouldAdvertise && isAdvertising) {
            if (prevVisible && prevProfile != null) {
                sendGoodbyeToConnectedPeers(prevProfile)
            }
            stopAdvertisingInternal()
        } else if (shouldAdvertise && (!isAdvertising || advertisedEndpointName != desiredEndpointName)) {
            if (isAdvertising) {
                stopAdvertisingInternal()
            }
            startAdvertisingInternal(desiredEndpointName)
        }

        if (!isDiscovering) {
            startDiscoveryInternal()
        }
    }

    fun tick(profile: PulseProfile, ghostMode: Boolean) {
        currentProfile = profile
        currentGhostMode = ghostMode
        val shouldAdvertise = profile.discoverable && !ghostMode
        val shouldDiscover = shouldAdvertise || ghostMode
        if (!shouldDiscover) return

        // Ensure discovery/advertising recover automatically if Android briefly bounced them
        if (shouldAdvertise && !isAdvertising) {
            val desiredName = NearbyMeshProtocol.encodeEndpointName(profile.userId, true, profile.nickname)
            startAdvertisingInternal(desiredName)
        }
        if (!isDiscovering) {
            startDiscoveryInternal()
        }

        // Try connecting any pending discovered endpoints (handles fallback tie-breaker)
        discoveredEndpoints.keys.toList().forEach { epId ->
            maybeInitiateConnection(epId)
        }

        // Maintain profiles & fresh heartbeats over connected endpoints
        val fullSig = profileSignature(profile)
        connectedEndpoints.entries.toList().forEach { (epId, uid) ->
            if (shouldAdvertise) {
                val alreadySentSig = sentFullSignatureByEndpoint[epId]
                val packet = if (alreadySentSig != fullSig) {
                    buildFullProfilePacket(profile)
                } else {
                    JSONObject().apply {
                        put("type", ShortRangeTransportManager.PACKET_HEARTBEAT)
                        put("userId", profile.userId)
                    }
                }
                scope.launch {
                    if (sendJsonOverEndpoint(epId, packet) && packet.optString("type") == ShortRangeTransportManager.PACKET_PROFILE) {
                        sentFullSignatureByEndpoint[epId] = fullSig
                    }
                }
            } else if (ghostMode && !peersWithFullProfile.contains(uid)) {
                scope.launch {
                    sendJsonOverEndpoint(epId, buildPingPullPacket(profile))
                }
            }
        }
    }

    fun sendGoodbyeToConnectedPeers(profile: PulseProfile) {
        val goodbye = buildCompactProfilePacket(profile).apply {
            put("discoverable", false)
        }
        val endpoints = connectedEndpoints.keys.toList()
        if (endpoints.isEmpty()) return
        val wire = NearbyMeshProtocol.encodeJsonWirePayloads(goodbye.toString())
        endpoints.forEach { epId ->
            try {
                wire.forEach { bytes ->
                    connectionsClient.sendPayload(epId, Payload.fromBytes(bytes))
                }
                sentFullSignatureByEndpoint.remove(epId)
            } catch (_: Exception) {
            }
        }
    }

    fun resetSentProfileCache() {
        sentFullSignatureByEndpoint.clear()
    }

    fun broadcastProfileToConnectedPeers(profile: PulseProfile, forceFull: Boolean) {
        if (!profile.discoverable || currentGhostMode) return
        val fullSig = profileSignature(profile)
        val packet = buildFullProfilePacket(profile)
        connectedEndpoints.keys.toList().forEach { epId ->
            if (forceFull || sentFullSignatureByEndpoint[epId] != fullSig) {
                scope.launch {
                    if (sendJsonOverEndpoint(epId, packet)) {
                        sentFullSignatureByEndpoint[epId] = fullSig
                    }
                }
            }
        }
    }

    suspend fun sendPacketToPeerSync(targetUid: String, packet: JSONObject): Boolean {
        val epId = uidToEndpoint[targetUid]
        if (epId != null && connectedEndpoints.containsKey(epId)) {
            val ok = sendJsonOverEndpoint(epId, packet)
            if (ok) return true
        }
        // Trigger fast reconnect if endpoint was discovered but disconnected
        discoveredEndpoints.values.firstOrNull { it.meta.userId == targetUid }?.let { peer ->
            maybeInitiateConnection(peer.endpointId, ignoreCooldown = true)
        }
        return false
    }

    fun hasConnectedEndpointFor(uid: String): Boolean {
        val ep = uidToEndpoint[uid] ?: return false
        return connectedEndpoints.containsKey(ep)
    }

    @Synchronized
    fun stop() {
        currentProfile = null
        currentGhostMode = false
        stopAdvertisingInternal()
        stopDiscoveryInternal()
        try {
            connectionsClient.stopAllEndpoints()
        } catch (_: Exception) {
        }
        discoveredEndpoints.clear()
        endpointToMeta.clear()
        connectedEndpoints.clear()
        uidToEndpoint.clear()
        inFlightConnectEndpoints.clear()
        pendingConnectionUids.clear()
        sentFullSignatureByEndpoint.clear()
        peersWithFullProfile.clear()
        reassembler.clear()
        updateActiveState()
    }

    private fun startAdvertisingInternal(endpointName: String) {
        val options = AdvertisingOptions.Builder()
            .setStrategy(Strategy.P2P_CLUSTER)
            .build()
        try {
            advertisedEndpointName = endpointName
            connectionsClient.startAdvertising(
                endpointName,
                NearbyMeshProtocol.SERVICE_ID,
                connectionLifecycleCallback,
                options,
            ).addOnSuccessListener {
                isAdvertising = true
                updateActiveState()
            }.addOnFailureListener { err ->
                val code = (err as? com.google.android.gms.common.api.ApiException)?.statusCode
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) {
                    isAdvertising = true
                } else {
                    isAdvertising = false
                    advertisedEndpointName = null
                    Log.w(TAG, "startAdvertising failed ($code): ${err.message}")
                }
                updateActiveState()
            }
        } catch (e: SecurityException) {
            isAdvertising = false
            advertisedEndpointName = null
            updateActiveState()
            Log.w(TAG, "startAdvertising permission denied: ${e.message}")
        } catch (e: Exception) {
            isAdvertising = false
            advertisedEndpointName = null
            updateActiveState()
            Log.w(TAG, "startAdvertising error: ${e.message}")
        }
    }

    private fun stopAdvertisingInternal() {
        try {
            connectionsClient.stopAdvertising()
        } catch (_: Exception) {
        }
        isAdvertising = false
        advertisedEndpointName = null
        updateActiveState()
    }

    private fun startDiscoveryInternal() {
        val options = DiscoveryOptions.Builder()
            .setStrategy(Strategy.P2P_CLUSTER)
            .build()
        try {
            connectionsClient.startDiscovery(
                NearbyMeshProtocol.SERVICE_ID,
                endpointDiscoveryCallback,
                options,
            ).addOnSuccessListener {
                isDiscovering = true
                updateActiveState()
            }.addOnFailureListener { err ->
                val code = (err as? com.google.android.gms.common.api.ApiException)?.statusCode
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) {
                    isDiscovering = true
                } else {
                    isDiscovering = false
                    Log.w(TAG, "startDiscovery failed ($code): ${err.message}")
                }
                updateActiveState()
            }
        } catch (e: SecurityException) {
            isDiscovering = false
            updateActiveState()
            Log.w(TAG, "startDiscovery permission denied: ${e.message}")
        } catch (e: Exception) {
            isDiscovering = false
            updateActiveState()
            Log.w(TAG, "startDiscovery error: ${e.message}")
        }
    }

    private fun stopDiscoveryInternal() {
        try {
            connectionsClient.stopDiscovery()
        } catch (_: Exception) {
        }
        isDiscovering = false
        updateActiveState()
    }

    private fun maybeInitiateConnection(endpointId: String, ignoreCooldown: Boolean = false) {
        val me = currentProfile ?: return
        val visible = me.discoverable && !currentGhostMode
        val shouldScan = visible || currentGhostMode
        if (!shouldScan) return

        val peer = discoveredEndpoints[endpointId] ?: return
        val remoteUid = peer.meta.userId
        if (remoteUid == me.userId) return
        if (connectedEndpoints.containsKey(endpointId) ||
            hasConnectedEndpointFor(remoteUid) ||
            pendingConnectionUids.contains(remoteUid) ||
            !inFlightConnectEndpoints.add(endpointId)
        ) {
            return
        }

        val now = System.currentTimeMillis()
        if (!ignoreCooldown && now - peer.lastAttemptMs < RETRY_CONNECT_COOLDOWN_MS) {
            inFlightConnectEndpoints.remove(endpointId)
            return
        }

        val canInitiate = NearbyMeshProtocol.shouldInitiateConnection(
            myUid = me.userId,
            iAmVisible = visible,
            remoteUid = remoteUid,
            remoteVisible = peer.meta.visible,
            elapsedSinceDiscoveredMs = now - peer.foundAtMs,
        )
        if (!canInitiate) {
            inFlightConnectEndpoints.remove(endpointId)
            return
        }

        peer.lastAttemptMs = now
        val localName = NearbyMeshProtocol.encodeEndpointName(me.userId, visible, me.nickname)
        try {
            connectionsClient.requestConnection(localName, endpointId, connectionLifecycleCallback)
                .addOnFailureListener { err ->
                    inFlightConnectEndpoints.remove(endpointId)
                    val code = (err as? com.google.android.gms.common.api.ApiException)?.statusCode
                    if (code == ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) {
                        markEndpointConnected(endpointId, remoteUid)
                    } else {
                        Log.w(TAG, "requestConnection($endpointId) failed ($code): ${err.message}")
                    }
                }
        } catch (e: SecurityException) {
            inFlightConnectEndpoints.remove(endpointId)
            Log.w(TAG, "requestConnection permission denied: ${e.message}")
        } catch (e: Exception) {
            inFlightConnectEndpoints.remove(endpointId)
            Log.w(TAG, "requestConnection error: ${e.message}")
        }
    }

    private fun markEndpointConnected(endpointId: String, remoteUid: String) {
        val prevEp = uidToEndpoint[remoteUid]
        if (prevEp != null && prevEp != endpointId) {
            connectedEndpoints.remove(prevEp)
        }
        connectedEndpoints[endpointId] = remoteUid
        uidToEndpoint[remoteUid] = endpointId
        updateActiveState()

        val me = currentProfile ?: return
        val visible = me.discoverable && !currentGhostMode
        scope.launch {
            if (visible) {
                // Stage 1: tiny instant profile packet so metadata & visibility arrive in milliseconds
                val compact = buildCompactProfilePacket(me).apply { put("needFull", true) }
                sendJsonOverEndpoint(endpointId, compact)
                // Stage 2: compact photo + full profile in one single-packet payload
                val fullSig = profileSignature(me)
                if (sendJsonOverEndpoint(endpointId, buildFullProfilePacket(me))) {
                    sentFullSignatureByEndpoint[endpointId] = fullSig
                }
            } else {
                sendJsonOverEndpoint(endpointId, buildPingPullPacket(me))
            }
            onPeerConnected(remoteUid)
        }
    }

    private fun handleDecodedJson(endpointId: String, json: JSONObject) {
        val type = json.optString("type")
        val transmitterUid = NearbyMeshProtocol.extractTransmitterUid(json)
        val me = currentProfile ?: return
        if (transmitterUid == me.userId) return

        if (transmitterUid.isNotBlank()) {
            connectedEndpoints[endpointId] = transmitterUid
            uidToEndpoint[transmitterUid] = endpointId
        }

        if (type == ShortRangeTransportManager.PACKET_PING_PULL) {
            if (me.discoverable && !currentGhostMode) {
                scope.launch {
                    val fullSig = profileSignature(me)
                    if (sendJsonOverEndpoint(endpointId, buildFullProfilePacket(me))) {
                        sentFullSignatureByEndpoint[endpointId] = fullSig
                    }
                }
            }
            return
        }

        if (type == ShortRangeTransportManager.PACKET_HEARTBEAT) {
            if (transmitterUid.isNotBlank()) {
                onPeerHeartbeat(transmitterUid)
            }
            return
        }

        if (type == ShortRangeTransportManager.PACKET_PROFILE && transmitterUid.isNotBlank()) {
            if (json.optString("avatarBase64").isNotBlank() || !json.optBoolean("discoverable", true)) {
                peersWithFullProfile.add(transmitterUid)
            }
            val fullSig = profileSignature(me)
            if (json.optBoolean("needFull", false) &&
                me.discoverable &&
                !currentGhostMode &&
                sentFullSignatureByEndpoint[endpointId] != fullSig
            ) {
                scope.launch {
                    if (sendJsonOverEndpoint(endpointId, buildFullProfilePacket(me))) {
                        sentFullSignatureByEndpoint[endpointId] = fullSig
                    }
                }
            }
        }

        onPacketReceived(json, "NEARBY")
    }

    private suspend fun sendJsonOverEndpoint(endpointId: String, packet: JSONObject): Boolean {
        val payloads = NearbyMeshProtocol.encodeJsonWirePayloads(packet.toString())
        for (bytes in payloads) {
            val ok = sendSinglePayloadBytes(endpointId, bytes)
            if (!ok) return false
        }
        return true
    }

    private suspend fun sendSinglePayloadBytes(endpointId: String, bytes: ByteArray): Boolean {
        return withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine { cont ->
                try {
                    connectionsClient.sendPayload(endpointId, Payload.fromBytes(bytes))
                        .addOnSuccessListener {
                            if (cont.isActive) cont.resume(true)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(false)
                        }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false
    }

    private fun updateActiveState() {
        val active = isAdvertising || isDiscovering || connectedEndpoints.isNotEmpty()
        if (activeFlag != active) {
            activeFlag = active
            onActiveChanged(active)
        }
    }

    private fun profileSignature(profile: PulseProfile): String =
        "${profile.nickname}|${profile.age}|${profile.gender}|${profile.bio}|" +
            "${profile.interests.joinToString()}|${profile.avatarPreset}|" +
            "${profile.avatarBase64?.hashCode()}|${profile.vibeZone}|" +
            "${profile.hiddenFromUids.joinToString()}|${profile.discoverable}"

    private companion object {
        private const val TAG = "NearbyConnections"
        private const val RETRY_CONNECT_COOLDOWN_MS = 2_200L
    }
}
