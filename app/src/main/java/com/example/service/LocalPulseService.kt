package com.example.service

import com.example.local.LocalConversationEntity
import com.example.local.LocalHiRequestEntity
import com.example.local.LocalJsonMapper
import com.example.local.LocalMessageEntity
import com.example.local.LocalPeerEntity
import com.example.local.LocalProfileEntity
import com.example.local.LocalSocialEntity
import com.example.local.NimaLocalDao
import com.example.local.toModel
import com.example.model.AvatarPresets
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.InfoRequestStatus
import com.example.model.MergeConversation
import com.example.model.MergeMessage
import com.example.model.MergeMessageType
import com.example.model.MergeStatus
import com.example.model.MergeWatchEvent
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.model.SocialInvolvement
import com.example.nearby.ShortRangeTransportManager
import com.example.util.AvatarUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Offline-first PulseService backed by Room local storage and short-range Wi-Fi Direct / NSD / BLE / NFC transport.
 * Requires zero internet connection or cloud account.
 */
class LocalPulseService(
    private val dao: NimaLocalDao,
    private val transport: ShortRangeTransportManager,
    private val localUserId: String,
) : PulseService {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastPeerProfileTs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var ghostModeActive: Boolean = false

    init {
        transport.setPacketListener { json, source ->
            scope.launch {
                handleIncomingPacket(json, source)
            }
        }
        transport.setSyncTickListener {
            scope.launch {
                syncPendingSignals()
            }
        }
    }

    override fun observeMyProfile(uid: String): Flow<PulseProfile?> =
        dao.observeProfile(uid)
            .map { it?.toModel() }
            .onEach { profile ->
                transport.updateMyProfile(profile)
            }

    override fun observeMySocial(uid: String): Flow<SocialInvolvement?> =
        dao.observeSocial(uid).map { it?.toModel() }

    override suspend fun saveProfile(profile: PulseProfile): Result<Unit> {
        return try {
            val uid = localUserId
            val trimmedNickname = profile.nickname.trim()
            require(trimmedNickname.length in 2..30) { "Nickname must be 2 to 30 characters." }
            val trimmedBio = profile.bio?.trim()?.takeIf { it.isNotEmpty() }?.take(240)
            val validAge = profile.age?.takeIf { it in 14L..120L }
            val trimmedGender = profile.gender?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
            val validInterests = profile.interests
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(8)
                .map { it.take(32) }
            val validZone = profile.vibeZone?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
            val validPreset = profile.avatarPreset.ifBlank { AvatarPresets.NEBULA }.take(40)
            val validBase64 = AvatarUtils.shrinkBase64IfOversized(profile.avatarBase64)
                ?.takeIf { it.isNotBlank() && it.length <= 200_000 }

            val existing = dao.getProfile(uid)
            val now = System.currentTimeMillis()
            val entity = LocalProfileEntity(
                userId = uid,
                nickname = trimmedNickname,
                bio = trimmedBio,
                age = validAge,
                gender = trimmedGender,
                interestsJson = LocalJsonMapper.encodeStringList(validInterests),
                avatarPreset = validPreset,
                avatarBase64 = validBase64,
                vibeZone = validZone,
                discoverable = profile.discoverable,
                hiddenFromUidsJson = existing?.hiddenFromUidsJson
                    ?: LocalJsonMapper.encodeStringList(profile.hiddenFromUids),
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now,
            )
            dao.upsertProfile(entity)
            transport.updateMyProfile(entity.toModel())
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun saveSocialInvolvement(social: SocialInvolvement): Result<Unit> {
        return try {
            val uid = localUserId
            val existing = dao.getSocial(uid)
            val now = System.currentTimeMillis()
            val entity = LocalSocialEntity(
                userId = uid,
                instagram = social.instagram?.trim()?.takeIf { it.isNotEmpty() }?.take(60),
                xHandle = social.xHandle?.trim()?.takeIf { it.isNotEmpty() }?.take(60),
                linkedin = social.linkedin?.trim()?.takeIf { it.isNotEmpty() }?.take(100),
                phone = social.phone?.trim()?.takeIf { it.isNotEmpty() }?.take(40),
                note = social.note?.trim()?.takeIf { it.isNotEmpty() }?.take(160),
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now,
            )
            dao.upsertSocial(entity)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setDiscoverable(uid: String, discoverable: Boolean): Result<Unit> {
        return try {
            val existing = dao.getProfile(localUserId)
                ?: return Result.failure(IllegalStateException("Create your profile first."))
            val updated = existing.copy(
                discoverable = discoverable,
                updatedAtMs = System.currentTimeMillis(),
            )
            dao.upsertProfile(updated)
            transport.updateMyProfile(updated.toModel())
            if (!discoverable && !ghostModeActive) {
                dao.deleteAllPeers()
                lastPeerProfileTs.clear()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setGhostMode(uid: String, ghostMode: Boolean): Result<Unit> {
        return try {
            ghostModeActive = ghostMode
            transport.updateGhostMode(ghostMode)
            if (!ghostMode && dao.getProfile(localUserId)?.discoverable != true) {
                dao.deleteAllPeers()
                lastPeerProfileTs.clear()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setHiddenFromUser(uid: String, targetUid: String, hidden: Boolean): Result<Unit> {
        return try {
            require(targetUid.isNotBlank() && targetUid != localUserId) { "Invalid contact ID." }
            val existing = dao.getProfile(localUserId)
                ?: return Result.failure(IllegalStateException("Create your profile first."))
            val currentList = LocalJsonMapper.decodeStringList(existing.hiddenFromUidsJson).toMutableSet()
            if (hidden) currentList.add(targetUid) else currentList.remove(targetUid)
            val nowMs = System.currentTimeMillis()
            val updated = existing.copy(
                hiddenFromUidsJson = LocalJsonMapper.encodeStringList(currentList.take(100)),
                updatedAtMs = nowMs,
            )
            dao.upsertProfile(updated)
            val model = updated.toModel()
            transport.updateMyProfile(model)
            sendToPeer(
                targetUid,
                JSONObject().apply {
                    put("type", PACKET_VISIBILITY)
                    put("userId", localUserId)
                    put("hiddenFromUids", JSONArray(model.hiddenFromUids))
                    put("ts", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun observeNearbyPulses(currentUid: String): Flow<List<PulseProfile>> =
        dao.observeDiscoverablePeers().map { peers ->
            peers.map { it.toModel() }
                .filter {
                    it.userId != currentUid &&
                        it.userId.isNotBlank() &&
                        !it.hiddenFromUids.contains(currentUid)
                }
        }

    override fun observeHiRequests(currentUid: String): Flow<List<HiRequest>> =
        dao.observeHiRequests().map { entities ->
            entities.map { it.toModel() }
                .filter { it.participants.contains(currentUid) }
                .groupBy { it.pairKey }
                .values
                .mapNotNull { group ->
                    group.maxByOrNull { (it.createdAt?.toDate()?.time ?: 0L) }
                }
                .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
        }

    override suspend fun sendHi(fromProfile: PulseProfile, toProfile: PulseProfile): Result<Unit> {
        return try {
            val uid = localUserId
            require(toProfile.userId.isNotBlank() && toProfile.userId != uid) { "Invalid target Pulse." }
            val pairKey = NimaConstants.buildPairKey(uid, toProfile.userId)

            val activeConv = dao.getActiveConversationByPair(pairKey)
            if (activeConv != null) {
                return Result.failure(IllegalStateException("You are already in an active Merge with ${toProfile.nickname}."))
            }

            val existingReqs = dao.getHiRequestsForPair(pairKey).map { it.toModel() }
            val nowMs = System.currentTimeMillis()
            val activeBan = existingReqs.firstOrNull { req ->
                req.parsedStatus == HiRequestStatus.BANNED &&
                    req.receiverId == toProfile.userId &&
                    req.banRemainingMillis(nowMs) > 0L
            }
            if (activeBan != null) {
                val remSec = ((activeBan.banRemainingMillis(nowMs) + 999L) / 1000L).coerceAtLeast(1L)
                return Result.failure(
                    IllegalStateException("You cannot send Hi to ${toProfile.nickname} for ${remSec / 60L}m ${remSec % 60L}s.")
                )
            }

            val incomingPending = existingReqs.firstOrNull { req ->
                req.parsedStatus == HiRequestStatus.PENDING &&
                    req.senderId == toProfile.userId &&
                    req.receiverId == uid &&
                    req.elapsedMillis(nowMs) < NimaConstants.HI_MISSED_AFTER_MS
            }
            if (incomingPending != null) {
                acceptHiRequest(incomingPending, fromProfile)
                return Result.success(Unit)
            }

            val hasOutgoingPending = existingReqs.any { req ->
                req.parsedStatus == HiRequestStatus.PENDING &&
                    req.senderId == uid &&
                    req.receiverId == toProfile.userId &&
                    req.elapsedMillis(nowMs) < NimaConstants.HI_MISSED_AFTER_MS
            }
            if (hasOutgoingPending) {
                return Result.failure(IllegalStateException("Hi already sent to ${toProfile.nickname}."))
            }

            val reqId = "hi_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val senderName = fromProfile.nickname.trim().ifBlank { "Pulse" }.take(30)
            val receiverName = toProfile.nickname.trim().ifBlank { "Pulse" }.take(30)
            val senderPreset = fromProfile.avatarPreset.ifBlank { AvatarPresets.NEBULA }.take(40)
            val receiverPreset = toProfile.avatarPreset.ifBlank { AvatarPresets.SOLARIS }.take(40)
            val participants = listOf(uid, toProfile.userId)

            val entity = LocalHiRequestEntity(
                id = reqId,
                senderId = uid,
                receiverId = toProfile.userId,
                participantsJson = LocalJsonMapper.encodeStringList(participants),
                pairKey = pairKey,
                senderNickname = senderName,
                receiverNickname = receiverName,
                senderAvatarPreset = senderPreset,
                receiverAvatarPreset = receiverPreset,
                status = HiRequestStatus.PENDING.raw,
                conversationId = null,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            dao.upsertHiRequest(entity)

            sendToPeer(
                toProfile.userId,
                JSONObject().apply {
                    put("type", PACKET_HI_SEND)
                    put("id", reqId)
                    put("senderId", uid)
                    put("receiverId", toProfile.userId)
                    put("pairKey", pairKey)
                    put("senderNickname", senderName)
                    put("receiverNickname", receiverName)
                    put("senderAvatarPreset", senderPreset)
                    put("receiverAvatarPreset", receiverPreset)
                    put("createdAtMs", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun acceptHiRequest(request: HiRequest, myProfile: PulseProfile): Result<String> {
        return try {
            val uid = localUserId
            check(uid == request.receiverId) { "Only the receiver can accept a Hi request." }
            val existingActive = dao.getActiveConversationByPair(request.pairKey)
            if (existingActive != null) {
                val existingReq = dao.getHiRequestById(request.id)
                if (existingReq != null) {
                    dao.upsertHiRequest(
                        existingReq.copy(
                            status = HiRequestStatus.ACCEPTED.raw,
                            conversationId = existingActive.id,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    )
                }
                return Result.success(existingActive.id)
            }

            val convId = "conv_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val nowMs = System.currentTimeMillis()
            val participants = listOf(request.senderId, request.receiverId)
            val myName = myProfile.nickname.ifBlank { request.receiverNickname }.take(30)
            val senderName = request.senderNickname.ifBlank { "Pulse" }.take(30)
            val myAvatar = myProfile.avatarPreset.ifBlank { request.receiverAvatarPreset }.take(40)
            val senderAvatar = request.senderAvatarPreset.ifBlank { AvatarPresets.NEBULA }.take(40)
            val namesMap = mapOf(request.senderId to senderName, request.receiverId to myName)
            val avatarsMap = mapOf(request.senderId to senderAvatar, request.receiverId to myAvatar)

            val convEntity = LocalConversationEntity(
                id = convId,
                pairKey = request.pairKey,
                participantsJson = LocalJsonMapper.encodeStringList(participants),
                participantNamesJson = LocalJsonMapper.encodeStringMap(namesMap),
                participantAvatarsJson = LocalJsonMapper.encodeStringMap(avatarsMap),
                status = MergeStatus.ACTIVE.raw,
                endedBy = null,
                lastMessageText = "Merge started · Say hi!",
                lastMessageSenderId = uid,
                lastActivityAtMs = nowMs,
                unreadByJson = LocalJsonMapper.encodeLongMap(
                    mapOf(request.senderId to 0L, request.receiverId to 0L)
                ),
                typingUidsJson = LocalJsonMapper.encodeStringList(emptyList()),
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            dao.upsertConversation(convEntity)

            val welcomeMsgId = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            dao.upsertMessage(
                LocalMessageEntity(
                    id = welcomeMsgId,
                    conversationId = convId,
                    participantsJson = LocalJsonMapper.encodeStringList(participants),
                    senderId = uid,
                    senderNickname = myName,
                    type = MergeMessageType.SYSTEM.raw,
                    text = "Connected for 10 minutes. Activity keeps the chat alive.",
                    requestStatus = null,
                    seenByJson = LocalJsonMapper.encodeStringList(listOf(uid)),
                    sharedProfileJson = null,
                    sharedSocialJson = null,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            )

            val pairReqs = dao.getHiRequestsForPair(request.pairKey)
            pairReqs.forEach { req ->
                if (req.id == request.id || req.status == HiRequestStatus.PENDING.raw) {
                    dao.upsertHiRequest(
                        req.copy(
                            status = HiRequestStatus.ACCEPTED.raw,
                            conversationId = convId,
                            updatedAtMs = nowMs,
                        )
                    )
                }
            }

            sendToPeer(
                request.senderId,
                JSONObject().apply {
                    put("type", PACKET_HI_ACCEPT)
                    put("requestId", request.id)
                    put("conversationId", convId)
                    put("pairKey", request.pairKey)
                    put("senderId", request.senderId)
                    put("receiverId", request.receiverId)
                    put("senderName", senderName)
                    put("receiverName", myName)
                    put("senderAvatar", senderAvatar)
                    put("receiverAvatar", myAvatar)
                    put("welcomeMessageId", welcomeMsgId)
                    put("nowMs", nowMs)
                }
            )
            Result.success(convId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun declineHiRequest(request: HiRequest): Result<Unit> {
        return try {
            val nowMs = System.currentTimeMillis()
            dao.getHiRequestById(request.id)?.let { req ->
                dao.upsertHiRequest(
                    req.copy(status = HiRequestStatus.DECLINED.raw, updatedAtMs = nowMs)
                )
            }
            sendToPeer(
                request.senderId,
                JSONObject().apply {
                    put("type", PACKET_HI_DECLINE)
                    put("requestId", request.id)
                    put("nowMs", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun banHiRequest(request: HiRequest): Result<Unit> {
        return try {
            val nowMs = System.currentTimeMillis()
            dao.getHiRequestById(request.id)?.let { req ->
                dao.upsertHiRequest(
                    req.copy(status = HiRequestStatus.BANNED.raw, updatedAtMs = nowMs)
                )
            }
            sendToPeer(
                request.senderId,
                JSONObject().apply {
                    put("type", PACKET_HI_BAN)
                    put("requestId", request.id)
                    put("nowMs", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun markHiRequestMissed(requestId: String): Result<Unit> {
        return try {
            dao.getHiRequestById(requestId)?.let { req ->
                dao.upsertHiRequest(
                    req.copy(status = HiRequestStatus.MISSED.raw, updatedAtMs = System.currentTimeMillis())
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteHiRequest(requestId: String): Result<Unit> {
        return try {
            dao.deleteHiRequestById(requestId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun observeActiveMerges(currentUid: String): Flow<List<MergeConversation>> =
        dao.observeConversations().map { list ->
            list.map { it.toModel() }
                .filter { it.participants.contains(currentUid) && it.parsedStatus == MergeStatus.ACTIVE }
        }

    override fun watchConversation(conversationId: String): Flow<MergeWatchEvent> =
        dao.observeConversation(conversationId).map { entity ->
            if (entity == null || entity.status == MergeStatus.ENDED.raw) {
                MergeWatchEvent.Ended
            } else {
                MergeWatchEvent.Active(entity.toModel())
            }
        }

    override fun observeMessages(conversationId: String, currentUid: String): Flow<List<MergeMessage>> =
        dao.observeMessages(conversationId).map { list ->
            list.map { it.toModel() }
                .filter { it.participants.contains(currentUid) }
        }

    override suspend fun sendMessage(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        text: String,
    ): Result<Unit> {
        return try {
            val uid = localUserId
            val trimmed = text.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= 1000)
            val nowMs = System.currentTimeMillis()
            val msgId = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val participants = listOf(uid, otherUid)
            val senderName = sender.nickname.ifBlank { "Pulse" }.take(30)

            dao.upsertMessage(
                LocalMessageEntity(
                    id = msgId,
                    conversationId = conversationId,
                    participantsJson = LocalJsonMapper.encodeStringList(participants),
                    senderId = uid,
                    senderNickname = senderName,
                    type = MergeMessageType.TEXT.raw,
                    text = trimmed,
                    requestStatus = null,
                    seenByJson = LocalJsonMapper.encodeStringList(listOf(uid)),
                    sharedProfileJson = null,
                    sharedSocialJson = null,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            )
            dao.getConversation(conversationId)?.let { conv ->
                val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                unread[otherUid] = (unread[otherUid] ?: 0L) + 1L
                unread[uid] = 0L
                val typing = LocalJsonMapper.decodeStringList(conv.typingUidsJson).filter { it != uid }
                dao.upsertConversation(
                    conv.copy(
                        lastMessageText = trimmed.take(500),
                        lastMessageSenderId = uid,
                        lastActivityAtMs = nowMs,
                        unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                        typingUidsJson = LocalJsonMapper.encodeStringList(typing),
                        updatedAtMs = nowMs,
                    )
                )
            }

            sendToPeer(
                otherUid,
                JSONObject().apply {
                    put("type", PACKET_CHAT_MSG)
                    put("msgId", msgId)
                    put("conversationId", conversationId)
                    put("senderId", uid)
                    put("otherUid", otherUid)
                    put("senderNickname", senderName)
                    put("text", trimmed)
                    put("nowMs", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun sendInfoRequest(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        type: MergeMessageType,
    ): Result<Unit> {
        return try {
            val uid = localUserId
            require(type == MergeMessageType.ABOUT_REQUEST || type == MergeMessageType.SOCIAL_REQUEST)
            val nowMs = System.currentTimeMillis()
            val msgId = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val participants = listOf(uid, otherUid)
            val senderName = sender.nickname.ifBlank { "Pulse" }.take(30)
            val label = if (type == MergeMessageType.ABOUT_REQUEST) {
                "Requested About Pulse"
            } else {
                "Requested Social Involvement"
            }

            dao.upsertMessage(
                LocalMessageEntity(
                    id = msgId,
                    conversationId = conversationId,
                    participantsJson = LocalJsonMapper.encodeStringList(participants),
                    senderId = uid,
                    senderNickname = senderName,
                    type = type.raw,
                    text = label,
                    requestStatus = InfoRequestStatus.PENDING.raw,
                    seenByJson = LocalJsonMapper.encodeStringList(listOf(uid)),
                    sharedProfileJson = null,
                    sharedSocialJson = null,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            )
            dao.getConversation(conversationId)?.let { conv ->
                val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                unread[otherUid] = (unread[otherUid] ?: 0L) + 1L
                unread[uid] = 0L
                dao.upsertConversation(
                    conv.copy(
                        lastMessageText = label,
                        lastMessageSenderId = uid,
                        lastActivityAtMs = nowMs,
                        unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                        updatedAtMs = nowMs,
                    )
                )
            }

            sendToPeer(
                otherUid,
                JSONObject().apply {
                    put("type", PACKET_INFO_REQ)
                    put("msgId", msgId)
                    put("conversationId", conversationId)
                    put("senderId", uid)
                    put("otherUid", otherUid)
                    put("senderNickname", senderName)
                    put("reqType", type.raw)
                    put("text", label)
                    put("nowMs", nowMs)
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun respondToInfoRequest(
        conversationId: String,
        message: MergeMessage,
        responder: PulseProfile,
        accept: Boolean,
    ): Result<Unit> {
        return try {
            val uid = localUserId
            if (message.parsedRequestStatus != InfoRequestStatus.PENDING) return Result.success(Unit)
            val nowMs = System.currentTimeMillis()
            val responderName = responder.nickname.ifBlank { "Pulse" }.take(30)
            val participants = message.participants.ifEmpty { listOf(uid, message.senderId) }
            val otherUid = participants.firstOrNull { it != uid } ?: message.senderId

            dao.getMessageById(message.id)?.let { reqEntity ->
                dao.upsertMessage(
                    reqEntity.copy(
                        requestStatus = if (accept) InfoRequestStatus.ACCEPTED.raw else InfoRequestStatus.DECLINED.raw,
                        updatedAtMs = nowMs,
                    )
                )
            }

            var sharedMsgEntity: LocalMessageEntity? = null
            var lastText = "Request declined"
            if (accept) {
                val sharedId = "msg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                if (message.parsedType == MergeMessageType.ABOUT_REQUEST) {
                    val profilePayload = mutableMapOf<String, Any?>(
                        "nickname" to responderName,
                        "bio" to responder.bio?.trim()?.takeIf { it.isNotEmpty() },
                        "age" to responder.age?.takeIf { it in 14L..120L },
                        "gender" to responder.gender?.trim()?.takeIf { it.isNotEmpty() },
                        "interests" to responder.interests.takeIf { it.isNotEmpty() },
                        "avatarPreset" to responder.avatarPreset.ifBlank { AvatarPresets.NEBULA },
                        "avatarBase64" to AvatarUtils.shrinkBase64IfOversized(responder.avatarBase64)?.takeIf { it.isNotBlank() },
                    ).filterValues { it != null }
                    lastText = "Shared About Pulse"
                    sharedMsgEntity = LocalMessageEntity(
                        id = sharedId,
                        conversationId = conversationId,
                        participantsJson = LocalJsonMapper.encodeStringList(participants),
                        senderId = uid,
                        senderNickname = responderName,
                        type = MergeMessageType.ABOUT_SHARED.raw,
                        text = "$responderName shared About Pulse",
                        requestStatus = null,
                        seenByJson = LocalJsonMapper.encodeStringList(listOf(uid)),
                        sharedProfileJson = LocalJsonMapper.encodeAnyMap(profilePayload),
                        sharedSocialJson = null,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                } else {
                    val social = dao.getSocial(uid)?.toModel()
                    val socialPayload = mutableMapOf<String, Any?>(
                        "instagram" to social?.instagram?.trim()?.takeIf { it.isNotEmpty() },
                        "xHandle" to social?.xHandle?.trim()?.takeIf { it.isNotEmpty() },
                        "linkedin" to social?.linkedin?.trim()?.takeIf { it.isNotEmpty() },
                        "phone" to social?.phone?.trim()?.takeIf { it.isNotEmpty() },
                        "note" to social?.note?.trim()?.takeIf { it.isNotEmpty() },
                    ).filterValues { it != null }.toMutableMap()
                    if (socialPayload.isEmpty()) {
                        socialPayload["note"] = "$responderName accepted, but hasn't added social handles yet."
                    }
                    lastText = "Shared Social Involvement"
                    sharedMsgEntity = LocalMessageEntity(
                        id = sharedId,
                        conversationId = conversationId,
                        participantsJson = LocalJsonMapper.encodeStringList(participants),
                        senderId = uid,
                        senderNickname = responderName,
                        type = MergeMessageType.SOCIAL_SHARED.raw,
                        text = "$responderName shared Social Involvement",
                        requestStatus = null,
                        seenByJson = LocalJsonMapper.encodeStringList(listOf(uid)),
                        sharedProfileJson = null,
                        sharedSocialJson = LocalJsonMapper.encodeAnyMap(socialPayload),
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                }
                dao.upsertMessage(sharedMsgEntity)
            }

            dao.getConversation(conversationId)?.let { conv ->
                val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                unread[otherUid] = (unread[otherUid] ?: 0L) + 1L
                dao.upsertConversation(
                    conv.copy(
                        lastMessageText = lastText,
                        lastMessageSenderId = uid,
                        lastActivityAtMs = nowMs,
                        unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                        updatedAtMs = nowMs,
                    )
                )
            }

            sendToPeer(
                otherUid,
                JSONObject().apply {
                    put("type", PACKET_INFO_RESP)
                    put("requestMsgId", message.id)
                    put("requestType", message.type)
                    put("conversationId", conversationId)
                    put("responderId", uid)
                    put("otherUid", otherUid)
                    put("responderName", responderName)
                    put("accept", accept)
                    put("lastText", lastText)
                    put("nowMs", nowMs)
                    if (sharedMsgEntity != null) {
                        put("sharedMsgId", sharedMsgEntity.id)
                        put("sharedType", sharedMsgEntity.type)
                        put("sharedText", sharedMsgEntity.text)
                        if (sharedMsgEntity.sharedProfileJson != null) {
                            put("sharedProfileJson", sharedMsgEntity.sharedProfileJson)
                        }
                        if (sharedMsgEntity.sharedSocialJson != null) {
                            put("sharedSocialJson", sharedMsgEntity.sharedSocialJson)
                        }
                    }
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun resendInfoRequest(
        conversationId: String,
        message: MergeMessage,
        otherUid: String,
    ): Result<Unit> {
        return try {
            val uid = localUserId
            if (otherUid.isBlank()) return Result.success(Unit)
            val existing = dao.getMessageById(message.id)
            if (existing != null && existing.requestStatus != InfoRequestStatus.PENDING.raw) {
                return Result.success(Unit)
            }
            val senderName = message.senderNickname.ifBlank {
                dao.getProfile(uid)?.nickname ?: "Pulse"
            }.take(30)
            val label = message.text ?: if (message.parsedType == MergeMessageType.ABOUT_REQUEST) {
                "Requested About Pulse"
            } else {
                "Requested Social Involvement"
            }
            sendToPeer(
                otherUid,
                JSONObject().apply {
                    put("type", PACKET_INFO_REQ)
                    put("msgId", message.id)
                    put("conversationId", conversationId)
                    put("senderId", uid)
                    put("otherUid", otherUid)
                    put("senderNickname", senderName)
                    put("reqType", message.type)
                    put("text", label)
                    put("nowMs", existing?.createdAtMs ?: System.currentTimeMillis())
                }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun cancelInfoRequest(messageId: String): Result<Unit> {
        return try {
            val uid = localUserId
            val existing = dao.getMessageById(messageId)
            if (existing != null && existing.requestStatus == InfoRequestStatus.PENDING.raw) {
                dao.deleteMessageById(messageId)
                val otherUid = LocalJsonMapper.decodeStringList(existing.participantsJson)
                    .firstOrNull { it != uid }
                if (!otherUid.isNullOrBlank()) {
                    sendToPeer(
                        otherUid,
                        JSONObject().apply {
                            put("type", PACKET_INFO_CANCEL)
                            put("msgId", messageId)
                            put("conversationId", existing.conversationId)
                        }
                    )
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun markMessagesSeen(
        conversationId: String,
        currentUid: String,
        unseenMessages: List<MergeMessage>,
    ): Result<Unit> {
        return try {
            val conv = dao.getConversation(conversationId) ?: return Result.success(Unit)
            val nowMs = System.currentTimeMillis()
            val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
            val hadUnread = (unread[currentUid] ?: 0L) > 0L
            val toMark = unseenMessages.filter {
                it.id.isNotBlank() && it.senderId != currentUid && !it.seenBy.contains(currentUid)
            }
            if (!hadUnread && toMark.isEmpty()) return Result.success(Unit)

            toMark.forEach { msg ->
                dao.getMessageById(msg.id)?.let { entity ->
                    val seen = LocalJsonMapper.decodeStringList(entity.seenByJson).toMutableSet()
                    seen.add(currentUid)
                    dao.upsertMessage(
                        entity.copy(
                            seenByJson = LocalJsonMapper.encodeStringList(seen.toList()),
                            updatedAtMs = nowMs,
                        )
                    )
                }
            }
            unread[currentUid] = 0L
            dao.upsertConversation(
                conv.copy(
                    unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                    lastActivityAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            )
            val otherUid = LocalJsonMapper.decodeStringList(conv.participantsJson).firstOrNull { it != currentUid }
            if (!otherUid.isNullOrBlank()) {
                sendToPeer(
                    otherUid,
                    JSONObject().apply {
                        put("type", PACKET_SEEN)
                        put("conversationId", conversationId)
                        put("seenByUid", currentUid)
                        put("msgIds", JSONArray(toMark.map { it.id }))
                        put("nowMs", nowMs)
                    }
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setTyping(
        conversationId: String,
        currentUid: String,
        isTyping: Boolean,
    ): Result<Unit> {
        return try {
            val conv = dao.getConversation(conversationId) ?: return Result.success(Unit)
            val nowMs = System.currentTimeMillis()
            val typing = LocalJsonMapper.decodeStringList(conv.typingUidsJson).toMutableSet()
            if (isTyping) typing.add(currentUid) else typing.remove(currentUid)
            dao.upsertConversation(
                conv.copy(
                    typingUidsJson = LocalJsonMapper.encodeStringList(typing.toList()),
                    lastActivityAtMs = if (isTyping) nowMs else conv.lastActivityAtMs,
                    updatedAtMs = nowMs,
                )
            )
            val otherUid = LocalJsonMapper.decodeStringList(conv.participantsJson).firstOrNull { it != currentUid }
            if (!otherUid.isNullOrBlank()) {
                sendToPeer(
                    otherUid,
                    JSONObject().apply {
                        put("type", PACKET_TYPING)
                        put("conversationId", conversationId)
                        put("uid", currentUid)
                        put("isTyping", isTyping)
                        put("nowMs", nowMs)
                    }
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun touchMergeActivity(conversationId: String): Result<Unit> {
        return try {
            val conv = dao.getConversation(conversationId) ?: return Result.success(Unit)
            val nowMs = System.currentTimeMillis()
            dao.upsertConversation(conv.copy(lastActivityAtMs = nowMs, updatedAtMs = nowMs))
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun endMerge(
        conversationId: String,
        endedByUid: String,
        pairKey: String,
    ): Result<Unit> {
        return try {
            val conv = dao.getConversation(conversationId)
            val otherUid = conv?.let {
                LocalJsonMapper.decodeStringList(it.participantsJson).firstOrNull { uid -> uid != endedByUid }
            }
            dao.deleteMessagesForConversation(conversationId)
            if (pairKey.isNotBlank()) {
                dao.deleteHiRequestsByPairKey(pairKey)
            }
            dao.deleteConversation(conversationId)
            if (!otherUid.isNullOrBlank()) {
                sendToPeer(
                    otherUid,
                    JSONObject().apply {
                        put("type", PACKET_END_MERGE)
                        put("conversationId", conversationId)
                        put("pairKey", pairKey)
                    }
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun handleIncomingPacket(json: JSONObject, source: String) {
        val type = json.optString("type")
        val nowMs = System.currentTimeMillis()
        when (type) {
            ShortRangeTransportManager.PACKET_HEARTBEAT -> {
                val peerUid = json.optString("userId")
                if (peerUid.isBlank() || peerUid == localUserId) return
                val existing = dao.getPeer(peerUid) ?: return
                if (existing.discoverable && nowMs - existing.lastSeenMs >= 6_000L) {
                    dao.upsertPeer(existing.copy(lastSeenMs = nowMs))
                }
            }
            ShortRangeTransportManager.PACKET_PROFILE -> {
                val peerUid = json.optString("userId")
                val isPreview = json.optBoolean("isPreview", false)
                val rawNickname = json.optString("nickname").trim().take(30)
                if (peerUid.isBlank() || rawNickname.isBlank() || peerUid == localUserId) return

                val packetTs = if (json.has("ts")) json.optLong("ts", -1L) else -1L
                val lastTs = lastPeerProfileTs[peerUid] ?: 0L
                val existingPeer = dao.getPeer(peerUid)
                val nickname = if (isPreview && existingPeer != null && existingPeer.nickname.isNotBlank()) {
                    existingPeer.nickname
                } else {
                    rawNickname
                }
                val newDiscoverable = json.optBoolean("discoverable", true)
                val incomingHasPhoto = json.optString("avatarBase64").isNotBlank()
                val needsInitialPhoto = incomingHasPhoto && existingPeer?.avatarBase64.isNullOrBlank()
                if (packetTs > 0L && packetTs < lastTs && newDiscoverable && !needsInitialPhoto) return
                if (packetTs > lastTs) {
                    lastPeerProfileTs[peerUid] = packetTs
                }

                val interests = mutableListOf<String>()
                json.optJSONArray("interests")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { interests.add(it) }
                    }
                }
                val hiddenList: List<String> = if (json.has("hiddenFromUids")) {
                    buildList {
                        val arr = json.optJSONArray("hiddenFromUids")
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                            }
                        }
                    }
                } else {
                    LocalJsonMapper.decodeStringList(existingPeer?.hiddenFromUidsJson)
                }

                val newBio = json.optString("bio").takeIf { it.isNotBlank() } ?: existingPeer?.bio
                val newAge = if (json.has("age")) json.optLong("age") else existingPeer?.age
                val newGender = json.optString("gender").takeIf { it.isNotBlank() } ?: existingPeer?.gender
                val newInterestsJson = LocalJsonMapper.encodeStringList(
                    if (interests.isNotEmpty()) interests else LocalJsonMapper.decodeStringList(existingPeer?.interestsJson)
                )
                val newPreset = json.optString("avatarPreset").ifBlank {
                    existingPeer?.avatarPreset ?: AvatarPresets.NEBULA
                }
                val newAvatarBase64 = json.optString("avatarBase64").takeIf { it.isNotBlank() }
                    ?: existingPeer?.avatarBase64
                val newVibeZone = json.optString("vibeZone").takeIf { it.isNotBlank() } ?: existingPeer?.vibeZone
                val newHiddenJson = LocalJsonMapper.encodeStringList(hiddenList)

                val unchanged = existingPeer != null &&
                    existingPeer.nickname == nickname &&
                    existingPeer.bio == newBio &&
                    existingPeer.age == newAge &&
                    existingPeer.gender == newGender &&
                    existingPeer.interestsJson == newInterestsJson &&
                    existingPeer.avatarPreset == newPreset &&
                    existingPeer.avatarBase64 == newAvatarBase64 &&
                    existingPeer.vibeZone == newVibeZone &&
                    existingPeer.discoverable == newDiscoverable &&
                    existingPeer.hiddenFromUidsJson == newHiddenJson

                if (unchanged && nowMs - existingPeer!!.lastSeenMs < 6_000L) {
                    return
                }

                dao.upsertPeer(
                    LocalPeerEntity(
                        userId = peerUid,
                        nickname = nickname,
                        bio = newBio,
                        age = newAge,
                        gender = newGender,
                        interestsJson = newInterestsJson,
                        avatarPreset = newPreset,
                        avatarBase64 = newAvatarBase64,
                        vibeZone = newVibeZone,
                        discoverable = newDiscoverable,
                        hiddenFromUidsJson = newHiddenJson,
                        transportSource = source,
                        endpointInfo = null,
                        lastSeenMs = nowMs,
                    )
                )
            }
            PACKET_VISIBILITY -> {
                val peerUid = json.optString("userId")
                if (peerUid.isBlank() || peerUid == localUserId) return
                val packetTs = if (json.has("ts")) json.optLong("ts", -1L) else -1L
                val lastTs = lastPeerProfileTs[peerUid] ?: 0L
                if (packetTs > 0L && packetTs < lastTs) return
                if (packetTs > lastTs) {
                    lastPeerProfileTs[peerUid] = packetTs
                }

                val existing = dao.getPeer(peerUid) ?: return
                val hiddenList = mutableListOf<String>()
                json.optJSONArray("hiddenFromUids")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { hiddenList.add(it) }
                    }
                }
                dao.upsertPeer(
                    existing.copy(
                        hiddenFromUidsJson = LocalJsonMapper.encodeStringList(hiddenList),
                        lastSeenMs = nowMs,
                    )
                )
            }
            PACKET_HI_SEND -> {
                val reqId = json.optString("id")
                val senderId = json.optString("senderId")
                val receiverId = json.optString("receiverId")
                val pairKey = json.optString("pairKey")
                if (reqId.isBlank() || senderId.isBlank() || receiverId != localUserId) return

                val myProfileEntity = dao.getProfile(localUserId)
                val myHiddenList = LocalJsonMapper.decodeStringList(myProfileEntity?.hiddenFromUidsJson)
                if (myHiddenList.contains(senderId)) return

                val existing = dao.getHiRequestById(reqId)
                if (existing != null) {
                    when (existing.status) {
                        HiRequestStatus.ACCEPTED.raw -> {
                            val conv = existing.conversationId?.let { dao.getConversation(it) }
                            if (conv != null) {
                                sendAcceptPacketForConversation(existing.id, existing.senderId, existing.receiverId, conv)
                            }
                        }
                        HiRequestStatus.DECLINED.raw -> {
                            sendToPeer(
                                senderId,
                                JSONObject().apply {
                                    put("type", PACKET_HI_DECLINE)
                                    put("requestId", existing.id)
                                    put("nowMs", existing.updatedAtMs)
                                }
                            )
                        }
                        HiRequestStatus.BANNED.raw -> {
                            sendToPeer(
                                senderId,
                                JSONObject().apply {
                                    put("type", PACKET_HI_BAN)
                                    put("requestId", existing.id)
                                    put("nowMs", existing.updatedAtMs)
                                }
                            )
                        }
                    }
                    return
                }

                val pairReqs = dao.getHiRequestsForPair(pairKey)
                val activeBan = pairReqs.firstOrNull { req ->
                    req.status == HiRequestStatus.BANNED.raw &&
                        req.receiverId == localUserId &&
                        nowMs - req.updatedAtMs < NimaConstants.BAN_DURATION_MS
                }
                if (activeBan != null) {
                    sendToPeer(
                        senderId,
                        JSONObject().apply {
                            put("type", PACKET_HI_BAN)
                            put("requestId", reqId)
                            put("nowMs", activeBan.updatedAtMs)
                        }
                    )
                    return
                }

                val existingActiveConv = dao.getActiveConversationByPair(pairKey)
                if (existingActiveConv != null) {
                    sendAcceptPacketForConversation(reqId, senderId, receiverId, existingActiveConv)
                    return
                }

                val incomingEntity = LocalHiRequestEntity(
                    id = reqId,
                    senderId = senderId,
                    receiverId = receiverId,
                    participantsJson = LocalJsonMapper.encodeStringList(listOf(senderId, receiverId)),
                    pairKey = pairKey,
                    senderNickname = json.optString("senderNickname", "Pulse"),
                    receiverNickname = json.optString("receiverNickname", "Pulse"),
                    senderAvatarPreset = json.optString("senderAvatarPreset", AvatarPresets.NEBULA),
                    receiverAvatarPreset = json.optString("receiverAvatarPreset", AvatarPresets.SOLARIS),
                    status = HiRequestStatus.PENDING.raw,
                    conversationId = null,
                    // Always stamp arrival using the receiving device's local clock to avoid clock-skew expiry
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
                dao.upsertHiRequest(incomingEntity)

                // Handle simultaneous mutual-Hi deterministically so both users enter the same Merge
                val myOutgoingPending = pairReqs.firstOrNull { req ->
                    req.senderId == localUserId &&
                        req.receiverId == senderId &&
                        req.status == HiRequestStatus.PENDING.raw &&
                        nowMs - req.createdAtMs < NimaConstants.HI_MISSED_AFTER_MS
                }
                if (myOutgoingPending != null && shouldAutoResolveMutualHi(localUserId, senderId)) {
                    val meProfile = myProfileEntity?.toModel() ?: PulseProfile(
                        userId = localUserId,
                        nickname = json.optString("receiverNickname", "Pulse"),
                        avatarPreset = json.optString("receiverAvatarPreset", AvatarPresets.SOLARIS),
                    )
                    acceptHiRequest(incomingEntity.toModel(), meProfile)
                }
            }
            PACKET_HI_ACCEPT -> {
                val requestId = json.optString("requestId")
                val convId = json.optString("conversationId")
                val pairKey = json.optString("pairKey")
                val senderId = json.optString("senderId")
                val receiverId = json.optString("receiverId")
                if (convId.isBlank()) return

                if (dao.getConversation(convId) == null) {
                    val participants = listOf(senderId, receiverId)
                    val senderName = json.optString("senderName", "Pulse")
                    val receiverName = json.optString("receiverName", "Pulse")
                    val senderAvatar = json.optString("senderAvatar", AvatarPresets.NEBULA)
                    val receiverAvatar = json.optString("receiverAvatar", AvatarPresets.SOLARIS)
                    val welcomeMsgId = json.optString("welcomeMessageId").ifBlank { "welcome_$convId" }
                    // Insert conversation before updating HiRequest status so auto-open watcher finds it active
                    dao.upsertConversation(
                        LocalConversationEntity(
                            id = convId,
                            pairKey = pairKey,
                            participantsJson = LocalJsonMapper.encodeStringList(participants),
                            participantNamesJson = LocalJsonMapper.encodeStringMap(
                                mapOf(senderId to senderName, receiverId to receiverName)
                            ),
                            participantAvatarsJson = LocalJsonMapper.encodeStringMap(
                                mapOf(senderId to senderAvatar, receiverId to receiverAvatar)
                            ),
                            status = MergeStatus.ACTIVE.raw,
                            endedBy = null,
                            lastMessageText = "Merge started · Say hi!",
                            lastMessageSenderId = receiverId,
                            lastActivityAtMs = nowMs,
                            unreadByJson = LocalJsonMapper.encodeLongMap(mapOf(senderId to 0L, receiverId to 0L)),
                            typingUidsJson = LocalJsonMapper.encodeStringList(emptyList()),
                            createdAtMs = nowMs,
                            updatedAtMs = nowMs,
                        )
                    )
                    if (dao.getMessageById(welcomeMsgId) == null) {
                        dao.upsertMessage(
                            LocalMessageEntity(
                                id = welcomeMsgId,
                                conversationId = convId,
                                participantsJson = LocalJsonMapper.encodeStringList(participants),
                                senderId = receiverId,
                                senderNickname = receiverName,
                                type = MergeMessageType.SYSTEM.raw,
                                text = "Connected for 10 minutes. Activity keeps the chat alive.",
                                requestStatus = null,
                                seenByJson = LocalJsonMapper.encodeStringList(listOf(receiverId)),
                                sharedProfileJson = null,
                                sharedSocialJson = null,
                                createdAtMs = nowMs,
                                updatedAtMs = nowMs,
                            )
                        )
                    }
                }

                dao.getHiRequestById(requestId)?.let { req ->
                    if (req.status != HiRequestStatus.ACCEPTED.raw || req.conversationId != convId) {
                        dao.upsertHiRequest(
                            req.copy(
                                status = HiRequestStatus.ACCEPTED.raw,
                                conversationId = convId,
                                updatedAtMs = nowMs,
                            )
                        )
                    }
                }
                if (pairKey.isNotBlank()) {
                    dao.getHiRequestsForPair(pairKey).forEach { req ->
                        if (req.status == HiRequestStatus.PENDING.raw) {
                            dao.upsertHiRequest(
                                req.copy(
                                    status = HiRequestStatus.ACCEPTED.raw,
                                    conversationId = convId,
                                    updatedAtMs = nowMs,
                                )
                            )
                        }
                    }
                }
            }
            PACKET_HI_DECLINE -> {
                val requestId = json.optString("requestId")
                dao.getHiRequestById(requestId)?.let { req ->
                    if (req.status != HiRequestStatus.DECLINED.raw) {
                        dao.upsertHiRequest(req.copy(status = HiRequestStatus.DECLINED.raw, updatedAtMs = nowMs))
                    }
                }
            }
            PACKET_HI_BAN -> {
                val requestId = json.optString("requestId")
                dao.getHiRequestById(requestId)?.let { req ->
                    if (req.status != HiRequestStatus.BANNED.raw) {
                        dao.upsertHiRequest(req.copy(status = HiRequestStatus.BANNED.raw, updatedAtMs = nowMs))
                    }
                }
            }
            PACKET_CHAT_MSG -> {
                val msgId = json.optString("msgId")
                val convId = json.optString("conversationId")
                val senderId = json.optString("senderId")
                val otherUid = json.optString("otherUid")
                val text = json.optString("text")
                if (msgId.isBlank() || convId.isBlank()) return
                if (dao.getMessageById(msgId) != null) return

                dao.upsertMessage(
                    LocalMessageEntity(
                        id = msgId,
                        conversationId = convId,
                        participantsJson = LocalJsonMapper.encodeStringList(listOf(senderId, otherUid)),
                        senderId = senderId,
                        senderNickname = json.optString("senderNickname", "Pulse"),
                        type = MergeMessageType.TEXT.raw,
                        text = text,
                        requestStatus = null,
                        seenByJson = LocalJsonMapper.encodeStringList(listOf(senderId)),
                        sharedProfileJson = null,
                        sharedSocialJson = null,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                )
                dao.getConversation(convId)?.let { conv ->
                    val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                    unread[localUserId] = (unread[localUserId] ?: 0L) + 1L
                    val typing = LocalJsonMapper.decodeStringList(conv.typingUidsJson).filter { it != senderId }
                    dao.upsertConversation(
                        conv.copy(
                            lastMessageText = text.take(500),
                            lastMessageSenderId = senderId,
                            lastActivityAtMs = nowMs,
                            unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                            typingUidsJson = LocalJsonMapper.encodeStringList(typing),
                            updatedAtMs = nowMs,
                        )
                    )
                }
            }
            PACKET_INFO_REQ -> {
                val msgId = json.optString("msgId")
                val convId = json.optString("conversationId")
                val senderId = json.optString("senderId")
                val otherUid = json.optString("otherUid")
                val label = json.optString("text")
                val reqType = json.optString("reqType")
                if (msgId.isBlank() || convId.isBlank()) return

                val existing = dao.getMessageById(msgId)
                if (existing != null) {
                    // Already answered — resend our response instead of resetting back to pending
                    if (existing.requestStatus != InfoRequestStatus.PENDING.raw) {
                        val accepted = existing.requestStatus == InfoRequestStatus.ACCEPTED.raw
                        val targetSharedType = if (existing.type == MergeMessageType.ABOUT_REQUEST.raw) {
                            MergeMessageType.ABOUT_SHARED.raw
                        } else {
                            MergeMessageType.SOCIAL_SHARED.raw
                        }
                        val sharedMsg = if (accepted) {
                            dao.getMessagesForConversationOnce(convId).lastOrNull {
                                it.type == targetSharedType && it.senderId == localUserId
                            }
                        } else {
                            null
                        }
                        val responderName = dao.getProfile(localUserId)?.nickname?.ifBlank { "Pulse" } ?: "Pulse"
                        sendToPeer(
                            senderId,
                            JSONObject().apply {
                                put("type", PACKET_INFO_RESP)
                                put("requestMsgId", existing.id)
                                put("requestType", existing.type)
                                put("conversationId", convId)
                                put("responderId", localUserId)
                                put("otherUid", senderId)
                                put("responderName", responderName)
                                put("accept", accepted)
                                put(
                                    "lastText",
                                    if (!accepted) "Request declined"
                                    else if (existing.type == MergeMessageType.ABOUT_REQUEST.raw) "Shared About Pulse"
                                    else "Shared Social Involvement"
                                )
                                put("nowMs", existing.updatedAtMs)
                                if (sharedMsg != null) {
                                    put("sharedMsgId", sharedMsg.id)
                                    put("sharedType", sharedMsg.type)
                                    put("sharedText", sharedMsg.text)
                                    if (sharedMsg.sharedProfileJson != null) {
                                        put("sharedProfileJson", sharedMsg.sharedProfileJson)
                                    }
                                    if (sharedMsg.sharedSocialJson != null) {
                                        put("sharedSocialJson", sharedMsg.sharedSocialJson)
                                    }
                                }
                            }
                        )
                    }
                    return
                }

                dao.upsertMessage(
                    LocalMessageEntity(
                        id = msgId,
                        conversationId = convId,
                        participantsJson = LocalJsonMapper.encodeStringList(listOf(senderId, otherUid)),
                        senderId = senderId,
                        senderNickname = json.optString("senderNickname", "Pulse"),
                        type = reqType,
                        text = label,
                        requestStatus = InfoRequestStatus.PENDING.raw,
                        seenByJson = LocalJsonMapper.encodeStringList(listOf(senderId)),
                        sharedProfileJson = null,
                        sharedSocialJson = null,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                )
                dao.getConversation(convId)?.let { conv ->
                    val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                    unread[localUserId] = (unread[localUserId] ?: 0L) + 1L
                    dao.upsertConversation(
                        conv.copy(
                            lastMessageText = label,
                            lastMessageSenderId = senderId,
                            lastActivityAtMs = nowMs,
                            unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                            updatedAtMs = nowMs,
                        )
                    )
                }
            }
            PACKET_INFO_CANCEL -> {
                val msgId = json.optString("msgId")
                if (msgId.isBlank()) return
                val existing = dao.getMessageById(msgId)
                if (existing != null && existing.requestStatus == InfoRequestStatus.PENDING.raw) {
                    dao.deleteMessageById(msgId)
                }
            }
            PACKET_INFO_RESP -> {
                val requestMsgId = json.optString("requestMsgId")
                val convId = json.optString("conversationId")
                val responderId = json.optString("responderId")
                val otherUid = json.optString("otherUid")
                val responderName = json.optString("responderName", "Pulse")
                val accept = json.optBoolean("accept", false)
                val lastText = json.optString("lastText")
                val sharedType = json.optString("sharedType")
                val inferredReqType = json.optString("requestType").ifBlank {
                    when (sharedType) {
                        MergeMessageType.ABOUT_SHARED.raw -> MergeMessageType.ABOUT_REQUEST.raw
                        MergeMessageType.SOCIAL_SHARED.raw -> MergeMessageType.SOCIAL_REQUEST.raw
                        else -> ""
                    }
                }
                val newStatus = if (accept) InfoRequestStatus.ACCEPTED.raw else InfoRequestStatus.DECLINED.raw

                val reqEntity = dao.getMessageById(requestMsgId)
                var hasNewUpdate = reqEntity != null && reqEntity.requestStatus != newStatus
                reqEntity?.let {
                    if (it.requestStatus != newStatus) {
                        dao.upsertMessage(
                            it.copy(
                                requestStatus = newStatus,
                                updatedAtMs = nowMs,
                            )
                        )
                    }
                }
                if (inferredReqType.isNotBlank() && convId.isNotBlank()) {
                    dao.getMessagesForConversationOnce(convId)
                        .filter {
                            it.type == inferredReqType &&
                                it.requestStatus == InfoRequestStatus.PENDING.raw &&
                                it.id != requestMsgId
                        }
                        .forEach { stalePending ->
                            hasNewUpdate = true
                            dao.upsertMessage(
                                stalePending.copy(
                                    requestStatus = newStatus,
                                    updatedAtMs = nowMs,
                                )
                            )
                        }
                }

                if (accept) {
                    val sharedMsgId = json.optString("sharedMsgId")
                    val sharedText = json.optString("sharedText")
                    if (sharedMsgId.isNotBlank() && dao.getMessageById(sharedMsgId) == null) {
                        hasNewUpdate = true
                        var sharedProfileJson = json.optString("sharedProfileJson").takeIf { it.isNotBlank() }
                        if (sharedProfileJson != null) {
                            try {
                                val profObj = JSONObject(sharedProfileJson)
                                if (profObj.optString("avatarBase64").isBlank()) {
                                    val cachedAvatar = dao.getPeer(responderId)?.avatarBase64
                                    if (!cachedAvatar.isNullOrBlank()) {
                                        profObj.put("avatarBase64", cachedAvatar)
                                        sharedProfileJson = profObj.toString()
                                    }
                                }
                            } catch (_: Exception) {
                            }
                        }
                        dao.upsertMessage(
                            LocalMessageEntity(
                                id = sharedMsgId,
                                conversationId = convId,
                                participantsJson = LocalJsonMapper.encodeStringList(listOf(responderId, otherUid)),
                                senderId = responderId,
                                senderNickname = responderName,
                                type = sharedType,
                                text = sharedText,
                                requestStatus = null,
                                seenByJson = LocalJsonMapper.encodeStringList(listOf(responderId)),
                                sharedProfileJson = sharedProfileJson,
                                sharedSocialJson = json.optString("sharedSocialJson").takeIf { it.isNotBlank() },
                                createdAtMs = nowMs,
                                updatedAtMs = nowMs,
                            )
                        )
                    }
                }
                if (hasNewUpdate) {
                    dao.getConversation(convId)?.let { conv ->
                        val unread = LocalJsonMapper.decodeLongMap(conv.unreadByJson).toMutableMap()
                        unread[localUserId] = (unread[localUserId] ?: 0L) + 1L
                        dao.upsertConversation(
                            conv.copy(
                                lastMessageText = lastText,
                                lastMessageSenderId = responderId,
                                lastActivityAtMs = nowMs,
                                unreadByJson = LocalJsonMapper.encodeLongMap(unread),
                                updatedAtMs = nowMs,
                            )
                        )
                    }
                }
            }
            PACKET_SEEN -> {
                val convId = json.optString("conversationId")
                val seenByUid = json.optString("seenByUid")
                val arr = json.optJSONArray("msgIds")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i)
                        dao.getMessageById(id)?.let { entity ->
                            val seen = LocalJsonMapper.decodeStringList(entity.seenByJson).toMutableSet()
                            if (seen.add(seenByUid)) {
                                dao.upsertMessage(
                                    entity.copy(
                                        seenByJson = LocalJsonMapper.encodeStringList(seen.toList()),
                                        updatedAtMs = nowMs,
                                    )
                                )
                            }
                        }
                    }
                }
                dao.getConversation(convId)?.let { conv ->
                    dao.upsertConversation(conv.copy(lastActivityAtMs = nowMs, updatedAtMs = nowMs))
                }
            }
            PACKET_TYPING -> {
                val convId = json.optString("conversationId")
                val uid = json.optString("uid")
                val isTyping = json.optBoolean("isTyping", false)
                dao.getConversation(convId)?.let { conv ->
                    val typing = LocalJsonMapper.decodeStringList(conv.typingUidsJson).toMutableSet()
                    if (isTyping) typing.add(uid) else typing.remove(uid)
                    dao.upsertConversation(
                        conv.copy(
                            typingUidsJson = LocalJsonMapper.encodeStringList(typing.toList()),
                            lastActivityAtMs = if (isTyping) nowMs else conv.lastActivityAtMs,
                            updatedAtMs = nowMs,
                        )
                    )
                }
            }
            PACKET_END_MERGE -> {
                val convId = json.optString("conversationId")
                val pairKey = json.optString("pairKey")
                dao.deleteMessagesForConversation(convId)
                if (pairKey.isNotBlank()) {
                    dao.deleteHiRequestsByPairKey(pairKey)
                }
                dao.deleteConversation(convId)
            }
        }
    }

    private fun sendToPeer(targetUid: String, packet: JSONObject) {
        if (!packet.has("fromUid")) {
            packet.put("fromUid", localUserId)
        }
        transport.sendPacketToPeer(targetUid, packet)
    }

    private suspend fun sendAcceptPacketForConversation(
        requestId: String,
        senderId: String,
        receiverId: String,
        conv: LocalConversationEntity,
    ) {
        val names = LocalJsonMapper.decodeStringMap(conv.participantNamesJson)
        val avatars = LocalJsonMapper.decodeStringMap(conv.participantAvatarsJson)
        val welcomeMsgId = dao.getMessagesForConversationOnce(conv.id)
            .firstOrNull { it.type == MergeMessageType.SYSTEM.raw }
            ?.id
            ?: "welcome_${conv.id}"
        sendToPeer(
            senderId,
            JSONObject().apply {
                put("type", PACKET_HI_ACCEPT)
                put("requestId", requestId)
                put("conversationId", conv.id)
                put("pairKey", conv.pairKey)
                put("senderId", senderId)
                put("receiverId", receiverId)
                put("senderName", names[senderId] ?: "Pulse")
                put("receiverName", names[receiverId] ?: "Pulse")
                put("senderAvatar", avatars[senderId] ?: AvatarPresets.NEBULA)
                put("receiverAvatar", avatars[receiverId] ?: AvatarPresets.SOLARIS)
                put("welcomeMessageId", welcomeMsgId)
                put("nowMs", conv.createdAtMs)
            }
        )
    }

    private suspend fun syncPendingSignals() {
        try {
            val nowMs = System.currentTimeMillis()
            dao.deleteStalePeers(nowMs - 65_000L)

            val allReqs = dao.getAllHiRequestsOnce()
            allReqs.forEach { req ->
                if (req.senderId == localUserId &&
                    req.status == HiRequestStatus.PENDING.raw &&
                    nowMs - req.createdAtMs < NimaConstants.HI_MISSED_AFTER_MS
                ) {
                    sendToPeer(
                        req.receiverId,
                        JSONObject().apply {
                            put("type", PACKET_HI_SEND)
                            put("id", req.id)
                            put("senderId", req.senderId)
                            put("receiverId", req.receiverId)
                            put("pairKey", req.pairKey)
                            put("senderNickname", req.senderNickname)
                            put("receiverNickname", req.receiverNickname)
                            put("senderAvatarPreset", req.senderAvatarPreset)
                            put("receiverAvatarPreset", req.receiverAvatarPreset)
                            put("createdAtMs", req.createdAtMs)
                        }
                    )
                } else if (req.receiverId == localUserId &&
                    req.status == HiRequestStatus.ACCEPTED.raw &&
                    !req.conversationId.isNullOrBlank() &&
                    nowMs - req.updatedAtMs <= 45_000L
                ) {
                    val conv = dao.getConversation(req.conversationId)
                    if (conv != null) {
                        sendAcceptPacketForConversation(req.id, req.senderId, req.receiverId, conv)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PACKET_VISIBILITY = "visibility"
        private const val PACKET_HI_SEND = "hi_send"
        private const val PACKET_HI_ACCEPT = "hi_accept"
        private const val PACKET_HI_DECLINE = "hi_decline"
        private const val PACKET_HI_BAN = "hi_ban"
        private const val PACKET_CHAT_MSG = "chat_msg"
        private const val PACKET_INFO_REQ = "info_req"
        private const val PACKET_INFO_CANCEL = "info_cancel"
        private const val PACKET_INFO_RESP = "info_resp"
        private const val PACKET_SEEN = "seen"
        private const val PACKET_TYPING = "typing"
        private const val PACKET_END_MERGE = "end_merge"

        internal fun shouldAutoResolveMutualHi(localUserId: String, remoteUserId: String): Boolean =
            localUserId.isNotBlank() && remoteUserId.isNotBlank() && localUserId < remoteUserId
    }
}
