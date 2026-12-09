package com.example.service

import android.content.Context
import com.example.R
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
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirebasePulseService(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) : PulseService {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing NIM.")

    override fun observeMyProfile(uid: String): Flow<PulseProfile?> = flow {
        if (uid.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "pulses/$uid"
        emitAll(
            db.collection("pulses").document(uid)
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(PulseProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    override fun observeMySocial(uid: String): Flow<SocialInvolvement?> = flow {
        if (uid.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "pulses/$uid/private/social"
        emitAll(
            db.collection("pulses").document(uid).collection("private").document("social")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(SocialInvolvement::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    override suspend fun saveProfile(profile: PulseProfile): Result<Unit> {
        var docPath = "pulses/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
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
            val validBase64 = profile.avatarBase64?.takeIf { it.isNotBlank() && it.length <= 200_000 }

            val docRef = db.collection("pulses").document(uid)
            docPath = docRef.path
            val exists = docRef.get().await().exists()

            if (!exists) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "nickname" to trimmedNickname,
                    "bio" to trimmedBio,
                    "age" to validAge,
                    "gender" to trimmedGender,
                    "interests" to validInterests,
                    "avatarPreset" to validPreset,
                    "avatarBase64" to validBase64,
                    "vibeZone" to validZone,
                    "discoverable" to profile.discoverable,
                    "hiddenFromUids" to emptyList<String>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != null }
                docRef.set(createPayload).await()
            } else {
                val updatePayload = mutableMapOf<String, Any>(
                    "nickname" to trimmedNickname,
                    "bio" to (trimmedBio ?: FieldValue.delete()),
                    "age" to (validAge ?: FieldValue.delete()),
                    "gender" to (trimmedGender ?: FieldValue.delete()),
                    "interests" to validInterests,
                    "avatarPreset" to validPreset,
                    "avatarBase64" to (validBase64 ?: FieldValue.delete()),
                    "vibeZone" to (validZone ?: FieldValue.delete()),
                    "discoverable" to profile.discoverable,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun saveSocialInvolvement(social: SocialInvolvement): Result<Unit> {
        var docPath = "pulses/${auth.currentUser?.uid ?: "unauthenticated"}/private/social"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("pulses").document(uid).collection("private").document("social")
            docPath = docRef.path
            val exists = docRef.get().await().exists()

            val instagram = social.instagram?.trim()?.takeIf { it.isNotEmpty() }?.take(60)
            val xHandle = social.xHandle?.trim()?.takeIf { it.isNotEmpty() }?.take(60)
            val linkedin = social.linkedin?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
            val phone = social.phone?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
            val note = social.note?.trim()?.takeIf { it.isNotEmpty() }?.take(160)

            if (!exists) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "instagram" to instagram,
                    "xHandle" to xHandle,
                    "linkedin" to linkedin,
                    "phone" to phone,
                    "note" to note,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != null }
                docRef.set(createPayload).await()
            } else {
                docRef.update(
                    mapOf(
                        "instagram" to (instagram ?: FieldValue.delete()),
                        "xHandle" to (xHandle ?: FieldValue.delete()),
                        "linkedin" to (linkedin ?: FieldValue.delete()),
                        "phone" to (phone ?: FieldValue.delete()),
                        "note" to (note ?: FieldValue.delete()),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun setDiscoverable(uid: String, discoverable: Boolean): Result<Unit> {
        val docPath = "pulses/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "Cannot update another user's discoverable state." }
            db.collection("pulses").document(uid)
                .update(
                    mapOf(
                        "discoverable" to discoverable,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun setHiddenFromUser(uid: String, targetUid: String, hidden: Boolean): Result<Unit> {
        val docPath = "pulses/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "Cannot update another user's visibility settings." }
            require(targetUid.isNotBlank() && targetUid != uid) { "Invalid contact UID." }
            db.collection("pulses").document(uid)
                .update(
                    mapOf(
                        "hiddenFromUids" to if (hidden) FieldValue.arrayUnion(targetUid) else FieldValue.arrayRemove(targetUid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override fun observeNearbyPulses(currentUid: String): Flow<List<PulseProfile>> = flow {
        if (currentUid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "pulses"
        emitAll(
            db.collection(path)
                .whereEqualTo("discoverable", true)
                .snapshots()
                .map { snap ->
                    snap.toObjects(PulseProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter {
                            it.userId != currentUid &&
                                it.userId.isNotBlank() &&
                                !it.hiddenFromUids.contains(currentUid)
                        }
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, currentUid)
                    throw error
                }
        )
    }

    override fun observeHiRequests(currentUid: String): Flow<List<HiRequest>> = flow {
        if (currentUid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "hi_requests"
        emitAll(
            db.collection(path)
                .whereArrayContains("participants", currentUid)
                .snapshots()
                .map { snap ->
                    // Bug #005: Deduplicate by pairKey keeping only the newest request per pair
                    val all = snap.toObjects(
                        HiRequest::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                    all.groupBy { it.pairKey }
                        .values
                        .mapNotNull { group ->
                            group.maxByOrNull { (it.createdAt ?: Timestamp(0, 0)).toDate().time }
                        }
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, currentUid)
                    throw error
                }
        )
    }

    override suspend fun sendHi(fromProfile: PulseProfile, toProfile: PulseProfile): Result<Unit> {
        var docPath = "hi_requests"
        return try {
            val uid = requireUserId()
            check(uid == fromProfile.userId) { "Sender mismatch." }
            require(toProfile.userId.isNotBlank() && toProfile.userId != uid) { "Invalid target Pulse." }

            val pairKey = NimaConstants.buildPairKey(uid, toProfile.userId)

            // Guard #1 (Bug #007): Block Hi if pair already has an active Merge conversation
            val existingConvs = db.collection("conversations")
                .whereArrayContains("participants", uid)
                .get()
                .await()
                .toObjects(MergeConversation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            if (existingConvs.any { it.pairKey == pairKey && it.parsedStatus == MergeStatus.ACTIVE }) {
                return Result.failure(IllegalStateException("You are already in an active Merge with ${toProfile.nickname}."))
            }

            // Guard #2 (Bug #005): Block repeated Hi while a pending request for this pair exists
            val existingReqs = db.collection("hi_requests")
                .whereArrayContains("participants", uid)
                .get()
                .await()
                .toObjects(HiRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                .filter { it.pairKey == pairKey }

            val nowMs = System.currentTimeMillis()
            val activeBan = existingReqs.firstOrNull { req ->
                req.parsedStatus == HiRequestStatus.BANNED &&
                    req.receiverId == toProfile.userId &&
                    req.banRemainingMillis(nowMs) > 0L
            }
            if (activeBan != null) {
                val remSec = ((activeBan.banRemainingMillis(nowMs) + 999L) / 1000L).coerceAtLeast(1L)
                val mins = remSec / 60L
                val secs = remSec % 60L
                return Result.failure(
                    IllegalStateException("You cannot send Hi to ${toProfile.nickname} for ${mins}m ${secs}s.")
                )
            }

            // Guard #2 (Bug #005): Block repeated Hi while a pending request for this pair exists
            val hasActivePending = existingReqs.any { req ->
                req.parsedStatus == HiRequestStatus.PENDING &&
                    req.elapsedMillis(nowMs) < NimaConstants.HI_MISSED_AFTER_MS
            }
            if (hasActivePending) {
                return Result.failure(IllegalStateException("A Hi request is already pending for ${toProfile.nickname}."))
            }

            val newDocRef = db.collection("hi_requests").document()
            docPath = newDocRef.path

            val payload = mapOf(
                "senderId" to uid,
                "receiverId" to toProfile.userId,
                "participants" to listOf(uid, toProfile.userId),
                "pairKey" to pairKey,
                "senderNickname" to fromProfile.nickname.trim().ifBlank { "Pulse" }.take(30),
                "receiverNickname" to toProfile.nickname.trim().ifBlank { "Pulse" }.take(30),
                "senderAvatarPreset" to fromProfile.avatarPreset.ifBlank { AvatarPresets.NEBULA }.take(40),
                "receiverAvatarPreset" to toProfile.avatarPreset.ifBlank { AvatarPresets.SOLARIS }.take(40),
                "status" to HiRequestStatus.PENDING.raw,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            newDocRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun acceptHiRequest(request: HiRequest, myProfile: PulseProfile): Result<String> {
        var opPath = "hi_requests/${request.id}"
        return try {
            val uid = requireUserId()
            check(uid == request.receiverId) { "Only the receiver can accept a Hi request." }
            require(request.id.isNotBlank()) { "Missing request ID." }

            // Avoid duplicate active Merge if one already exists for this pair
            val existingConvs = db.collection("conversations")
                .whereArrayContains("participants", uid)
                .get()
                .await()
                .toObjects(MergeConversation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val existingActive = existingConvs.firstOrNull {
                it.pairKey == request.pairKey && it.parsedStatus == MergeStatus.ACTIVE
            }
            if (existingActive != null) {
                db.collection("hi_requests").document(request.id).update(
                    mapOf(
                        "status" to HiRequestStatus.ACCEPTED.raw,
                        "conversationId" to existingActive.id,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                return Result.success(existingActive.id)
            }

            val convRef = db.collection("conversations").document()
            val convId = convRef.id
            val welcomeMsgRef = convRef.collection("messages").document()
            val reqRef = db.collection("hi_requests").document(request.id)
            opPath = convRef.path

            val participants = listOf(request.senderId, request.receiverId)
            val myName = myProfile.nickname.ifBlank { request.receiverNickname }.take(30)
            val senderName = request.senderNickname.ifBlank { "Pulse" }.take(30)
            val myAvatar = myProfile.avatarPreset.ifBlank { request.receiverAvatarPreset }.take(40)
            val senderAvatar = request.senderAvatarPreset.ifBlank { AvatarPresets.NEBULA }.take(40)

            val batch = db.batch()
            batch.set(
                convRef,
                mapOf(
                    "pairKey" to request.pairKey,
                    "participants" to participants,
                    "participantNames" to mapOf(
                        request.senderId to senderName,
                        request.receiverId to myName,
                    ),
                    "participantAvatars" to mapOf(
                        request.senderId to senderAvatar,
                        request.receiverId to myAvatar,
                    ),
                    "status" to MergeStatus.ACTIVE.raw,
                    "lastMessageText" to "Merge started · Say hi!",
                    "lastMessageSenderId" to uid,
                    "lastActivityAt" to FieldValue.serverTimestamp(),
                    "unreadBy" to mapOf(
                        request.senderId to 0L,
                        request.receiverId to 0L,
                    ),
                    "typingUids" to emptyList<String>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.set(
                welcomeMsgRef,
                mapOf(
                    "conversationId" to convId,
                    "participants" to participants,
                    "senderId" to uid,
                    "senderNickname" to myName,
                    "type" to MergeMessageType.SYSTEM.raw,
                    "text" to "Pulses merged for 10 minutes. Activity keeps the connection alive.",
                    "seenBy" to listOf(uid),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.update(
                reqRef,
                mapOf(
                    "status" to HiRequestStatus.ACCEPTED.raw,
                    "conversationId" to convId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(convId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, opPath)
            Result.failure(e)
        }
    }

    override suspend fun declineHiRequest(request: HiRequest): Result<Unit> {
        val docPath = "hi_requests/${request.id}"
        return try {
            val uid = requireUserId()
            check(uid == request.receiverId) { "Only receiver can decline." }
            if (request.id.isBlank()) return Result.success(Unit)
            db.collection("hi_requests").document(request.id)
                .update(
                    mapOf(
                        "status" to HiRequestStatus.DECLINED.raw,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun banHiRequest(request: HiRequest): Result<Unit> {
        val docPath = "hi_requests/${request.id}"
        return try {
            val uid = requireUserId()
            check(uid == request.receiverId) { "Only receiver can ban." }
            if (request.id.isBlank()) return Result.success(Unit)
            db.collection("hi_requests").document(request.id)
                .update(
                    mapOf(
                        "status" to HiRequestStatus.BANNED.raw,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun markHiRequestMissed(requestId: String): Result<Unit> {
        val docPath = "hi_requests/$requestId"
        return try {
            requireUserId()
            if (requestId.isBlank()) return Result.success(Unit)
            db.collection("hi_requests").document(requestId)
                .update(
                    mapOf(
                        "status" to HiRequestStatus.MISSED.raw,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteHiRequest(requestId: String): Result<Unit> {
        val docPath = "hi_requests/$requestId"
        return try {
            requireUserId()
            if (requestId.isBlank()) return Result.success(Unit)
            db.collection("hi_requests").document(requestId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override fun observeActiveMerges(currentUid: String): Flow<List<MergeConversation>> = flow {
        if (currentUid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "conversations"
        emitAll(
            db.collection(path)
                .whereArrayContains("participants", currentUid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        MergeConversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .filter { it.parsedStatus == MergeStatus.ACTIVE }
                        .sortedByDescending { it.lastActivityAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, currentUid)
                    throw error
                }
        )
    }

    override fun watchConversation(conversationId: String): Flow<MergeWatchEvent> = flow {
        if (conversationId.isBlank()) {
            emit(MergeWatchEvent.Ended)
            return@flow
        }
        val uid = auth.currentUser?.uid
        val path = "conversations/$conversationId"
        emitAll(
            db.collection("conversations").document(conversationId)
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) {
                        MergeWatchEvent.Ended
                    } else {
                        val conv = snap.toObject(
                            MergeConversation::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                        if (conv == null || conv.parsedStatus == MergeStatus.ENDED) {
                            MergeWatchEvent.Ended
                        } else {
                            MergeWatchEvent.Active(conv)
                        }
                    }
                }
                .catch { error ->
                    // During remote delete/disconnect race, if auth is still valid log cleanly
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError?.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                        emit(MergeWatchEvent.Ended)
                    } else {
                        logStreamError(error, OperationType.GET, path, uid ?: "")
                        throw error
                    }
                }
        )
    }

    override fun observeMessages(conversationId: String, currentUid: String): Flow<List<MergeMessage>> = flow {
        if (conversationId.isBlank() || currentUid.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "conversations/$conversationId/messages"
        emitAll(
            db.collection("conversations").document(conversationId).collection("messages")
                .whereArrayContains("participants", currentUid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(MergeMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt ?: Timestamp(Long.MAX_VALUE / 2, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError?.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                        emit(emptyList())
                    } else {
                        logStreamError(error, OperationType.LIST, path, currentUid)
                        throw error
                    }
                }
        )
    }

    override suspend fun sendMessage(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        text: String,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        val msgRef = convRef.collection("messages").document()
        return try {
            val uid = requireUserId()
            check(uid == sender.userId)
            val trimmed = text.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= 1000) { "Message must be 1 to 1000 characters." }

            val participants = listOf(uid, otherUid)
            val senderName = sender.nickname.ifBlank { "Pulse" }.take(30)

            val batch = db.batch()
            batch.set(
                msgRef,
                mapOf(
                    "conversationId" to conversationId,
                    "participants" to participants,
                    "senderId" to uid,
                    "senderNickname" to senderName,
                    "type" to MergeMessageType.TEXT.raw,
                    "text" to trimmed,
                    "seenBy" to listOf(uid),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.update(
                convRef,
                mapOf(
                    "lastMessageText" to trimmed.take(500),
                    "lastMessageSenderId" to uid,
                    "lastActivityAt" to FieldValue.serverTimestamp(),
                    "unreadBy.$otherUid" to FieldValue.increment(1L),
                    "unreadBy.$uid" to 0L,
                    "typingUids" to FieldValue.arrayRemove(uid),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, msgRef.path)
            Result.failure(e)
        }
    }

    override suspend fun sendInfoRequest(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        type: MergeMessageType,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        val msgRef = convRef.collection("messages").document()
        return try {
            val uid = requireUserId()
            check(uid == sender.userId)
            require(type == MergeMessageType.ABOUT_REQUEST || type == MergeMessageType.SOCIAL_REQUEST)

            val participants = listOf(uid, otherUid)
            val senderName = sender.nickname.ifBlank { "Pulse" }.take(30)
            val label = if (type == MergeMessageType.ABOUT_REQUEST) {
                "Requested About Pulse"
            } else {
                "Requested Social Involvement"
            }

            val batch = db.batch()
            batch.set(
                msgRef,
                mapOf(
                    "conversationId" to conversationId,
                    "participants" to participants,
                    "senderId" to uid,
                    "senderNickname" to senderName,
                    "type" to type.raw,
                    "text" to label,
                    "requestStatus" to InfoRequestStatus.PENDING.raw,
                    "seenBy" to listOf(uid),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.update(
                convRef,
                mapOf(
                    "lastMessageText" to label,
                    "lastMessageSenderId" to uid,
                    "lastActivityAt" to FieldValue.serverTimestamp(),
                    "unreadBy.$otherUid" to FieldValue.increment(1L),
                    "unreadBy.$uid" to 0L,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, msgRef.path)
            Result.failure(e)
        }
    }

    override suspend fun respondToInfoRequest(
        conversationId: String,
        message: MergeMessage,
        responder: PulseProfile,
        accept: Boolean,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        val reqMsgRef = convRef.collection("messages").document(message.id)
        return try {
            val uid = requireUserId()
            check(uid == responder.userId && uid != message.senderId) {
                "Only the request recipient can accept or decline."
            }
            if (message.parsedRequestStatus != InfoRequestStatus.PENDING) {
                return Result.success(Unit)
            }

            val responderName = responder.nickname.ifBlank { "Pulse" }.take(30)
            val participants = message.participants.ifEmpty { listOf(uid, message.senderId) }
            val otherUid = participants.firstOrNull { it != uid } ?: message.senderId

            if (!accept) {
                val batch = db.batch()
                batch.update(
                    reqMsgRef,
                    mapOf(
                        "requestStatus" to InfoRequestStatus.DECLINED.raw,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                batch.update(
                    convRef,
                    mapOf(
                        "lastMessageText" to "Request declined",
                        "lastMessageSenderId" to uid,
                        "lastActivityAt" to FieldValue.serverTimestamp(),
                        "unreadBy.$otherUid" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                batch.commit().await()
                return Result.success(Unit)
            }

            // Accepted: build shared payload matching SharedAboutCardData / SharedSocialCardData keys 1:1
            val sharedMsgRef = convRef.collection("messages").document()
            val batch = db.batch()
            batch.update(
                reqMsgRef,
                mapOf(
                    "requestStatus" to InfoRequestStatus.ACCEPTED.raw,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            )

            if (message.parsedType == MergeMessageType.ABOUT_REQUEST) {
                val profilePayload = mutableMapOf<String, Any?>(
                    "nickname" to responderName,
                    "bio" to responder.bio?.trim()?.takeIf { it.isNotEmpty() },
                    "age" to responder.age?.takeIf { it in 14L..120L },
                    "gender" to responder.gender?.trim()?.takeIf { it.isNotEmpty() },
                    "interests" to responder.interests.takeIf { it.isNotEmpty() },
                    "avatarPreset" to responder.avatarPreset.ifBlank { AvatarPresets.NEBULA },
                    "avatarBase64" to responder.avatarBase64?.takeIf { it.isNotBlank() },
                ).filterValues { it != null }

                batch.set(
                    sharedMsgRef,
                    mapOf(
                        "conversationId" to conversationId,
                        "participants" to participants,
                        "senderId" to uid,
                        "senderNickname" to responderName,
                        "type" to MergeMessageType.ABOUT_SHARED.raw,
                        "text" to "$responderName shared About Pulse",
                        "seenBy" to listOf(uid),
                        "sharedProfile" to profilePayload,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                batch.update(
                    convRef,
                    mapOf(
                        "lastMessageText" to "Shared About Pulse",
                        "lastMessageSenderId" to uid,
                        "lastActivityAt" to FieldValue.serverTimestamp(),
                        "unreadBy.$otherUid" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            } else {
                // Read responder's own private social doc
                val socialSnap = db.collection("pulses").document(uid)
                    .collection("private").document("social")
                    .get()
                    .await()
                val social = socialSnap.toObject(
                    SocialInvolvement::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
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

                batch.set(
                    sharedMsgRef,
                    mapOf(
                        "conversationId" to conversationId,
                        "participants" to participants,
                        "senderId" to uid,
                        "senderNickname" to responderName,
                        "type" to MergeMessageType.SOCIAL_SHARED.raw,
                        "text" to "$responderName shared Social Involvement",
                        "seenBy" to listOf(uid),
                        "sharedSocial" to socialPayload,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                batch.update(
                    convRef,
                    mapOf(
                        "lastMessageText" to "Shared Social Involvement",
                        "lastMessageSenderId" to uid,
                        "lastActivityAt" to FieldValue.serverTimestamp(),
                        "unreadBy.$otherUid" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, reqMsgRef.path)
            Result.failure(e)
        }
    }

    override suspend fun markMessagesSeen(
        conversationId: String,
        currentUid: String,
        unseenMessages: List<MergeMessage>,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        return try {
            val uid = requireUserId()
            check(uid == currentUid)
            if (conversationId.isBlank()) return Result.success(Unit)

            val convSnap = convRef.get().await()
            if (!convSnap.exists()) return Result.success(Unit)
            val conv = convSnap.toObject(
                MergeConversation::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            if (conv == null || conv.parsedStatus == MergeStatus.ENDED) return Result.success(Unit)

            val hadUnread = conv.unreadCountFor(uid) > 0L
            val msgsToMark = unseenMessages.filter {
                it.id.isNotBlank() && it.senderId != uid && !it.seenBy.contains(uid)
            }

            if (!hadUnread && msgsToMark.isEmpty()) return Result.success(Unit)

            val batch = db.batch()
            msgsToMark.take(400).forEach { msg ->
                batch.update(
                    convRef.collection("messages").document(msg.id),
                    mapOf(
                        "seenBy" to FieldValue.arrayUnion(uid),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            }
            val convUpdates = mutableMapOf<String, Any>(
                "unreadBy.$uid" to 0L,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            // Meaningful activity: receiving & viewing incoming messages extends Merge timer
            if (msgsToMark.isNotEmpty() || hadUnread) {
                convUpdates["lastActivityAt"] = FieldValue.serverTimestamp()
            }
            batch.update(convRef, convUpdates)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, convRef.path)
            Result.failure(e)
        }
    }

    override suspend fun setTyping(
        conversationId: String,
        currentUid: String,
        isTyping: Boolean,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        return try {
            val uid = requireUserId()
            check(uid == currentUid)
            val updates = mutableMapOf<String, Any>(
                "typingUids" to if (isTyping) FieldValue.arrayUnion(uid) else FieldValue.arrayRemove(uid),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (isTyping) {
                updates["lastActivityAt"] = FieldValue.serverTimestamp()
            }
            convRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Non-fatal if conversation was just deleted
            handleFirestoreError(e, OperationType.UPDATE, convRef.path)
            Result.failure(e)
        }
    }

    override suspend fun touchMergeActivity(conversationId: String): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        return try {
            requireUserId()
            convRef.update(
                mapOf(
                    "lastActivityAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, convRef.path)
            Result.failure(e)
        }
    }

    override suspend fun endMerge(
        conversationId: String,
        endedByUid: String,
        pairKey: String,
    ): Result<Unit> {
        val convRef = db.collection("conversations").document(conversationId)
        return try {
            val uid = requireUserId()
            check(uid == endedByUid)

            // 1. Mark conversation ended first so the remote participant leaves immediately
            val convSnap = convRef.get().await()
            if (convSnap.exists()) {
                val status = convSnap.getString("status")
                if (status != MergeStatus.ENDED.raw) {
                    try {
                        convRef.update(
                            mapOf(
                                "status" to MergeStatus.ENDED.raw,
                                "endedBy" to uid,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        ).await()
                    } catch (_: Exception) {
                        // Continue cleanup if already ended/deleted concurrently
                    }
                }
            }

            // 2. Safely delete all messages in chunks of 400 (Firestore batch limit is 500)
            val msgDocs = convRef.collection("messages")
                .whereArrayContains("participants", uid)
                .get()
                .await()
                .documents
            for (chunk in msgDocs.chunked(400)) {
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }

            // 3. Clean up hi_requests for this pair so Hi becomes available again immediately
            if (pairKey.isNotBlank()) {
                val reqDocs = db.collection("hi_requests")
                    .whereArrayContains("participants", uid)
                    .get()
                    .await()
                    .documents
                    .filter { it.getString("pairKey") == pairKey }
                for (chunk in reqDocs.chunked(400)) {
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }

            // 4. Delete the conversation document itself
            if (convRef.get().await().exists()) {
                convRef.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, convRef.path)
            Result.failure(e)
        }
    }

    private fun logStreamError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String,
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val toLog = firestoreError ?: error
        if (auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(toLog, operationType, path)
        }
    }
}
