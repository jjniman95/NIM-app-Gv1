package com.example.service

import com.example.model.HiRequest
import com.example.model.MergeConversation
import com.example.model.MergeMessage
import com.example.model.MergeMessageType
import com.example.model.MergeWatchEvent
import com.example.model.PulseProfile
import com.example.model.SocialInvolvement
import kotlinx.coroutines.flow.Flow

/**
 * Storage-agnostic service abstraction for NIMA Pulses, Hi requests, and Merge conversations.
 * Screens and ViewModels depend strictly on this interface so Firestore can later be swapped
 * for a local/nearby peer-to-peer implementation.
 */
interface PulseService {
    fun observeMyProfile(uid: String): Flow<PulseProfile?>
    fun observeMySocial(uid: String): Flow<SocialInvolvement?>
    suspend fun saveProfile(profile: PulseProfile): Result<Unit>
    suspend fun saveSocialInvolvement(social: SocialInvolvement): Result<Unit>
    suspend fun setDiscoverable(uid: String, discoverable: Boolean): Result<Unit>
    suspend fun setGhostMode(uid: String, ghostMode: Boolean): Result<Unit> = Result.success(Unit)
    suspend fun setHiddenFromUser(uid: String, targetUid: String, hidden: Boolean): Result<Unit>

    fun observeNearbyPulses(currentUid: String): Flow<List<PulseProfile>>
    fun observeHiRequests(currentUid: String): Flow<List<HiRequest>>

    suspend fun sendHi(fromProfile: PulseProfile, toProfile: PulseProfile): Result<Unit>
    suspend fun acceptHiRequest(request: HiRequest, myProfile: PulseProfile): Result<String>
    suspend fun declineHiRequest(request: HiRequest): Result<Unit>
    suspend fun banHiRequest(request: HiRequest): Result<Unit>
    suspend fun markHiRequestMissed(requestId: String): Result<Unit>
    suspend fun deleteHiRequest(requestId: String): Result<Unit>

    fun observeActiveMerges(currentUid: String): Flow<List<MergeConversation>>
    fun watchConversation(conversationId: String): Flow<MergeWatchEvent>
    fun observeMessages(conversationId: String, currentUid: String): Flow<List<MergeMessage>>

    suspend fun sendMessage(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        text: String,
    ): Result<Unit>

    suspend fun sendInfoRequest(
        conversationId: String,
        sender: PulseProfile,
        otherUid: String,
        type: MergeMessageType,
    ): Result<Unit>

    suspend fun respondToInfoRequest(
        conversationId: String,
        message: MergeMessage,
        responder: PulseProfile,
        accept: Boolean,
    ): Result<Unit>

    suspend fun resendInfoRequest(
        conversationId: String,
        message: MergeMessage,
        otherUid: String,
    ): Result<Unit> = Result.success(Unit)

    suspend fun cancelInfoRequest(
        messageId: String,
    ): Result<Unit> = Result.success(Unit)

    suspend fun markMessagesSeen(
        conversationId: String,
        currentUid: String,
        unseenMessages: List<MergeMessage>,
    ): Result<Unit>

    suspend fun setTyping(
        conversationId: String,
        currentUid: String,
        isTyping: Boolean,
    ): Result<Unit>

    suspend fun touchMergeActivity(conversationId: String): Result<Unit>

    suspend fun endMerge(
        conversationId: String,
        endedByUid: String,
        pairKey: String,
    ): Result<Unit>
}
