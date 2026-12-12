package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.MergeConversation
import com.example.model.MergeMessage
import com.example.model.MergeMessageType
import com.example.model.MergeWatchEvent
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.model.SocialInvolvement
import com.example.model.UiState
import com.example.service.PulseService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface NimaNavEvent {
    data class OpenMerge(val conversationId: String) : NimaNavEvent
    data class ReturnToNearby(val message: String? = null) : NimaNavEvent
}

class NimaViewModel(
    private val pulseService: PulseService,
    val currentUserId: String,
) : ViewModel() {

    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    val nowMillis: StateFlow<Long> = _nowMillis.asStateFlow()

    private val _dismissedPopupIds = MutableStateFlow<Set<String>>(emptySet())
    private val _silencedSendersUntil = MutableStateFlow<Map<String, Long>>(emptyMap())
    val silencedSendersUntil: StateFlow<Map<String, Long>> = _silencedSendersUntil.asStateFlow()

    private val _sendingHiToIds = MutableStateFlow<Set<String>>(emptySet())
    val sendingHiToIds: StateFlow<Set<String>> = _sendingHiToIds.asStateFlow()

    private val _ghostMode = MutableStateFlow(false)
    val ghostMode: StateFlow<Boolean> = _ghostMode.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _navEvents = MutableSharedFlow<NimaNavEvent>(extraBufferCapacity = 8)
    val navEvents: SharedFlow<NimaNavEvent> = _navEvents.asSharedFlow()

    // Track outgoing pending request IDs and pairKeys sent during this session so sender auto-opens accepted Merge
    private val knownOutgoingPendingIds = mutableSetOf<String>()
    private val sentPairKeysInSession = mutableSetOf<String>()
    private val autoOpenedConvIds = mutableSetOf<String>()
    private val markedMissedIds = mutableSetOf<String>()
    private val deletingExpiredIds = mutableSetOf<String>()

    val myProfileState: StateFlow<UiState<PulseProfile?>> =
        pulseService.observeMyProfile(currentUserId)
            .map<PulseProfile?, UiState<PulseProfile?>> { UiState.Success(it) }
            .catch { emit(unwrapStreamError(it, "Failed to load profile")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val mySocialState: StateFlow<UiState<SocialInvolvement?>> =
        pulseService.observeMySocial(currentUserId)
            .map<SocialInvolvement?, UiState<SocialInvolvement?>> { UiState.Success(it) }
            .catch { emit(unwrapStreamError(it, "Failed to load social details")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val nearbyPulsesState: StateFlow<UiState<List<PulseProfile>>> =
        pulseService.observeNearbyPulses(currentUserId)
            .map<List<PulseProfile>, UiState<List<PulseProfile>>> { UiState.Success(it) }
            .catch { emit(unwrapStreamError(it, "Failed to discover nearby Pulses")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val hiRequestsState: StateFlow<UiState<List<HiRequest>>> =
        pulseService.observeHiRequests(currentUserId)
            .map<List<HiRequest>, UiState<List<HiRequest>>> { list ->
                UiState.Success(list)
            }
            .catch { emit(unwrapStreamError(it, "Failed to observe Hi requests")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val activeMergesState: StateFlow<UiState<List<MergeConversation>>> =
        pulseService.observeActiveMerges(currentUserId)
            .map<List<MergeConversation>, UiState<List<MergeConversation>>> { UiState.Success(it) }
            .catch { emit(unwrapStreamError(it, "Failed to observe active Merges")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val hasUnreadMerges: StateFlow<Boolean> = activeMergesState
        .map { state ->
            (state as? UiState.Success)?.data?.any { it.unreadCountFor(currentUserId) > 0L } == true
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    val visibleHiRequests: StateFlow<List<HiRequest>> = combine(
        hiRequestsState,
        nowMillis,
    ) { state, now ->
        val list = (state as? UiState.Success)?.data ?: emptyList()
        list.filter { req ->
            if (req.parsedStatus == HiRequestStatus.BANNED) {
                req.banElapsedMillis(now) < NimaConstants.BAN_DURATION_MS
            } else {
                req.elapsedMillis(now) < NimaConstants.HI_DELETE_AFTER_MS
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val pendingIncomingCount: StateFlow<Int> = combine(
        visibleHiRequests,
        nowMillis,
    ) { list, now ->
        list.count {
            it.receiverId == currentUserId &&
                it.parsedStatus == HiRequestStatus.PENDING &&
                it.elapsedMillis(now) < NimaConstants.HI_MISSED_AFTER_MS
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), 0)

    val visiblePopupRequest: StateFlow<HiRequest?> = combine(
        visibleHiRequests,
        nowMillis,
        _dismissedPopupIds,
        _silencedSendersUntil,
    ) { requests, now, dismissed, silenced ->
        requests.firstOrNull { req ->
            val silencedUntil = silenced[req.senderId] ?: 0L
            req.receiverId == currentUserId &&
                req.parsedStatus == HiRequestStatus.PENDING &&
                req.elapsedMillis(now) < NimaConstants.HI_POPUP_VISIBLE_MS &&
                !dismissed.contains(req.id) &&
                now >= silencedUntil
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    // Active Merge Conversation watching state
    private var conversationWatchJob: Job? = null
    private var messagesWatchJob: Job? = null
    private var pendingInfoSyncJob: Job? = null
    private var typingIdleJob: Job? = null
    private var lastTypingTouchMs = 0L
    private var isEndingMerge = false
    private val respondingInfoIds = mutableSetOf<String>()
    private val sendingInfoTypes = mutableSetOf<MergeMessageType>()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _activeConversation = MutableStateFlow<MergeConversation?>(null)
    val activeConversation: StateFlow<MergeConversation?> = _activeConversation.asStateFlow()

    private val _conversationMessages = MutableStateFlow<List<MergeMessage>>(emptyList())
    val conversationMessages: StateFlow<List<MergeMessage>> = _conversationMessages.asStateFlow()

    val mergeRemainingSeconds: StateFlow<Int> = combine(
        _activeConversation,
        nowMillis,
    ) { conv, now ->
        if (conv == null) 600
        else (conv.remainingMillis(NimaConstants.MERGE_DURATION_MS, now) / 1000L).toInt().coerceAtLeast(0)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), 600)

    init {
        startClockAndLifecycleTicker()
        observeOutgoingAcceptance()
    }

    private fun startClockAndLifecycleTicker() {
        viewModelScope.launch {
            var tickCounter = 0
            while (isActive) {
                val now = System.currentTimeMillis()
                _nowMillis.value = now
                tickCounter++

                // Enforce Hi lifecycle timing every 5 seconds
                if (tickCounter % 5 == 0) {
                    enforceHiRequestLifecycle(now)
                }

                // Check active Merge expiry
                val activeConv = _activeConversation.value
                if (activeConv != null && !isEndingMerge) {
                    val remaining = activeConv.remainingMillis(NimaConstants.MERGE_DURATION_MS, now)
                    if (remaining <= 0L) {
                        handleMergeExpired(activeConv)
                    }
                }
                delay(1000L)
            }
        }
    }

    private fun observeOutgoingAcceptance() {
        viewModelScope.launch {
            hiRequestsState.collect { state ->
                val requests = (state as? UiState.Success)?.data ?: return@collect
                requests.forEach { req ->
                    val isTrackedSender = req.senderId == currentUserId ||
                        sentPairKeysInSession.contains(req.pairKey)
                    if (isTrackedSender) {
                        if (req.parsedStatus == HiRequestStatus.PENDING) {
                            knownOutgoingPendingIds.add(req.id)
                            sentPairKeysInSession.add(req.pairKey)
                        } else if (
                            req.parsedStatus == HiRequestStatus.ACCEPTED &&
                            (knownOutgoingPendingIds.contains(req.id) || sentPairKeysInSession.contains(req.pairKey)) &&
                            !req.conversationId.isNullOrBlank() &&
                            autoOpenedConvIds.add(req.conversationId)
                        ) {
                            knownOutgoingPendingIds.remove(req.id)
                            sentPairKeysInSession.remove(req.pairKey)
                            _navEvents.tryEmit(NimaNavEvent.OpenMerge(req.conversationId))
                        }
                    }
                }
            }
        }
    }

    private suspend fun enforceHiRequestLifecycle(now: Long) {
        val requests = (hiRequestsState.value as? UiState.Success)?.data ?: return
        for (req in requests) {
            if (req.id.isBlank()) continue
            if (req.parsedStatus == HiRequestStatus.BANNED) {
                if (req.banElapsedMillis(now) >= NimaConstants.BAN_DURATION_MS) {
                    if (deletingExpiredIds.add(req.id)) {
                        pulseService.deleteHiRequest(req.id)
                    }
                }
                continue
            }
            val elapsed = req.elapsedMillis(now)
            if (elapsed >= NimaConstants.HI_DELETE_AFTER_MS) {
                if (deletingExpiredIds.add(req.id)) {
                    pulseService.deleteHiRequest(req.id)
                }
            } else if (
                elapsed >= NimaConstants.HI_MISSED_AFTER_MS &&
                req.parsedStatus == HiRequestStatus.PENDING &&
                markedMissedIds.add(req.id)
            ) {
                pulseService.markHiRequestMissed(req.id)
            }
        }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun saveProfile(profile: PulseProfile, social: SocialInvolvement? = null, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val res = pulseService.saveProfile(profile.copy(userId = currentUserId))
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to save profile"
                return@launch
            }
            if (social != null) {
                val socialRes = pulseService.saveSocialInvolvement(social.copy(userId = currentUserId))
                if (socialRes.isFailure) {
                    _actionMessage.value = socialRes.exceptionOrNull()?.localizedMessage ?: "Failed to save social details"
                    return@launch
                }
            }
            _actionMessage.value = "Profile saved"
            onSuccess()
        }
    }

    fun setDiscoverable(discoverable: Boolean) {
        viewModelScope.launch {
            if (discoverable && _ghostMode.value) {
                _ghostMode.value = false
                pulseService.setGhostMode(currentUserId, false)
            }
            val res = pulseService.setDiscoverable(currentUserId, discoverable)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to update status"
            }
        }
    }

    fun setGhostMode(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val myProfile = (myProfileState.value as? UiState.Success)?.data
                if (myProfile?.discoverable == true) {
                    pulseService.setDiscoverable(currentUserId, false)
                }
            }
            _ghostMode.value = enabled
            val res = pulseService.setGhostMode(currentUserId, enabled)
            if (res.isFailure) {
                _ghostMode.value = false
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to update Ghost mode"
            }
        }
    }

    fun syncRadioReadiness(radiosReady: Boolean) {
        if (!radiosReady) {
            val myProfile = (myProfileState.value as? UiState.Success)?.data
            val wasDiscoverable = myProfile?.discoverable == true
            val wasGhost = _ghostMode.value
            if (wasDiscoverable || wasGhost) {
                viewModelScope.launch {
                    if (wasGhost) {
                        _ghostMode.value = false
                        pulseService.setGhostMode(currentUserId, false)
                    }
                    if (wasDiscoverable) {
                        pulseService.setDiscoverable(currentUserId, false)
                    }
                }
            }
        }
    }

    fun setHiddenFromUser(target: PulseProfile, hidden: Boolean) {
        viewModelScope.launch {
            val res = pulseService.setHiddenFromUser(currentUserId, target.userId, hidden)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to update visibility"
            } else {
                _actionMessage.value = if (hidden) {
                    "You are now invisible to ${target.nickname}"
                } else {
                    "You are visible to ${target.nickname} again"
                }
            }
        }
    }

    fun sendHi(target: PulseProfile) {
        if (_ghostMode.value) {
            _actionMessage.value = "Ghost Mode is active. Turn on Discovery to send a Hi."
            return
        }
        val myProfile = (myProfileState.value as? UiState.Success)?.data
        if (myProfile == null) {
            _actionMessage.value = "Complete your NIM profile first."
            return
        }
        if (_sendingHiToIds.value.contains(target.userId)) return

        // UI-side active Merge guard (Bug #007)
        val activeMerges = (activeMergesState.value as? UiState.Success)?.data ?: emptyList()
        val pairKey = NimaConstants.buildPairKey(currentUserId, target.userId)
        if (activeMerges.any { it.pairKey == pairKey }) {
            _actionMessage.value = "You are already merged with ${target.nickname}."
            return
        }

        // UI-side 10-minute ban guard & pending Hi guard (Bug #005)
        val now = _nowMillis.value
        val requests = visibleHiRequests.value
        val activeBan = requests.firstOrNull {
            it.pairKey == pairKey &&
                it.senderId == currentUserId &&
                it.receiverId == target.userId &&
                it.banRemainingMillis(now) > 0L
        }
        if (activeBan != null) {
            val remSec = ((activeBan.banRemainingMillis(now) + 999L) / 1000L).coerceAtLeast(1L)
            _actionMessage.value = "Hi paused for ${target.nickname} (${remSec / 60L}m ${remSec % 60L}s left)."
            return
        }

        val incomingPending = requests.firstOrNull {
            it.pairKey == pairKey &&
                it.senderId == target.userId &&
                it.receiverId == currentUserId &&
                it.parsedStatus == HiRequestStatus.PENDING &&
                it.elapsedMillis(now) < NimaConstants.HI_MISSED_AFTER_MS
        }
        if (incomingPending != null) {
            acceptHiRequest(incomingPending)
            return
        }

        val hasPending = requests.any {
            it.pairKey == pairKey &&
                it.senderId == currentUserId &&
                it.parsedStatus == HiRequestStatus.PENDING &&
                it.elapsedMillis(now) < NimaConstants.HI_MISSED_AFTER_MS
        }
        if (hasPending) {
            _actionMessage.value = "Hi already sent to ${target.nickname}."
            return
        }

        _sendingHiToIds.value = _sendingHiToIds.value + target.userId
        sentPairKeysInSession.add(pairKey)
        viewModelScope.launch {
            try {
                val result = pulseService.sendHi(myProfile, target)
                if (result.isFailure) {
                    _actionMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Could not send Hi"
                } else {
                    _actionMessage.value = "Hi sent to ${target.nickname}"
                }
            } finally {
                _sendingHiToIds.value = _sendingHiToIds.value - target.userId
            }
        }
    }

    fun dismissPopupOnly(requestId: String) {
        // Swipe away hides the popup only; does NOT decline or delete
        _dismissedPopupIds.value = _dismissedPopupIds.value + requestId
    }

    fun silenceSenderForFiveMinutes(request: HiRequest) {
        val until = System.currentTimeMillis() + NimaConstants.SILENCE_DURATION_MS
        _silencedSendersUntil.value = _silencedSendersUntil.value + (request.senderId to until)
        _dismissedPopupIds.value = _dismissedPopupIds.value + request.id
        _actionMessage.value = "Silenced ${request.senderNickname} for 5 minutes"
    }

    fun acceptHiRequest(request: HiRequest) {
        val myProfile = (myProfileState.value as? UiState.Success)?.data
        if (myProfile == null) {
            _actionMessage.value = "Complete your profile before merging."
            return
        }
        viewModelScope.launch {
            _dismissedPopupIds.value = _dismissedPopupIds.value + request.id
            val res = pulseService.acceptHiRequest(request, myProfile)
            res.onSuccess { convId ->
                autoOpenedConvIds.add(convId)
                _navEvents.tryEmit(NimaNavEvent.OpenMerge(convId))
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to start Merge"
            }
        }
    }

    fun declineHiRequest(request: HiRequest) {
        viewModelScope.launch {
            _dismissedPopupIds.value = _dismissedPopupIds.value + request.id
            val res = pulseService.declineHiRequest(request)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to decline Hi"
            }
        }
    }

    fun banHiRequest(request: HiRequest) {
        viewModelScope.launch {
            _dismissedPopupIds.value = _dismissedPopupIds.value + request.id
            val res = pulseService.banHiRequest(request)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to ban contact"
            } else {
                _actionMessage.value = "${request.senderNickname} cannot send Hi for 10 minutes"
            }
        }
    }

    /**
     * Starts observing a Merge conversation and its messages. Must be paired with stopWatchingConversation()
     * when leaving ConversationScreen so listeners and timers cancel cleanly (Bug #008 + #011).
     */
    fun startWatchingConversation(conversationId: String) {
        if (_activeConversationId.value == conversationId && conversationWatchJob != null) return
        stopWatchingConversation()
        isEndingMerge = false
        _activeConversationId.value = conversationId

        conversationWatchJob = viewModelScope.launch {
            pulseService.watchConversation(conversationId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Conversation watch failed", firestoreError ?: error)
                    leaveEndedMergeLocally("Merge ended")
                }
                .collect { event ->
                    when (event) {
                        is MergeWatchEvent.Active -> {
                            _activeConversation.value = event.conversation
                            // If unread for me, mark seen immediately
                            if (event.conversation.unreadCountFor(currentUserId) > 0L) {
                                val currentMsgs = _conversationMessages.value
                                pulseService.markMessagesSeen(conversationId, currentUserId, currentMsgs)
                            }
                        }
                        MergeWatchEvent.Ended -> {
                            leaveEndedMergeLocally("Merge ended")
                        }
                    }
                }
        }

        messagesWatchJob = viewModelScope.launch {
            pulseService.observeMessages(conversationId, currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Messages watch failed", firestoreError ?: error)
                }
                .collect { msgs ->
                    _conversationMessages.value = msgs
                    val unseen = msgs.filter {
                        it.senderId != currentUserId && !it.seenBy.contains(currentUserId)
                    }
                    if (unseen.isNotEmpty() && !isEndingMerge) {
                        pulseService.markMessagesSeen(conversationId, currentUserId, unseen)
                    }
                }
        }
        pendingInfoSyncJob = viewModelScope.launch {
            while (isActive && !isEndingMerge) {
                delay(5000L)
                val conv = _activeConversation.value ?: continue
                val otherUid = conv.otherParticipantId(currentUserId)
                if (otherUid.isBlank()) continue
                val pendingOutgoing = _conversationMessages.value.filter { msg ->
                    msg.senderId == currentUserId &&
                        msg.parsedRequestStatus == com.example.model.InfoRequestStatus.PENDING &&
                        (msg.parsedType == MergeMessageType.ABOUT_REQUEST || msg.parsedType == MergeMessageType.SOCIAL_REQUEST)
                }
                pendingOutgoing.forEach { msg ->
                    pulseService.resendInfoRequest(conversationId, msg, otherUid)
                }
            }
        }
    }

    fun stopWatchingConversation() {
        typingIdleJob?.cancel()
        typingIdleJob = null
        pendingInfoSyncJob?.cancel()
        pendingInfoSyncJob = null
        conversationWatchJob?.cancel()
        conversationWatchJob = null
        messagesWatchJob?.cancel()
        messagesWatchJob = null
        respondingInfoIds.clear()
        sendingInfoTypes.clear()
        _activeConversationId.value = null
        _activeConversation.value = null
        _conversationMessages.value = emptyList()
    }

    fun sendChatMessage(text: String) {
        val conv = _activeConversation.value ?: return
        val me = (myProfileState.value as? UiState.Success)?.data ?: return
        val otherUid = conv.otherParticipantId(currentUserId)
        if (otherUid.isBlank()) return

        viewModelScope.launch {
            val res = pulseService.sendMessage(conv.id, me, otherUid, text)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to send message"
            }
        }
    }

    fun onComposerTextChanged(text: String) {
        val convId = _activeConversationId.value ?: return
        if (isEndingMerge) return
        val now = System.currentTimeMillis()
        if (text.isNotBlank() && now - lastTypingTouchMs > 4000L) {
            lastTypingTouchMs = now
            viewModelScope.launch {
                pulseService.setTyping(convId, currentUserId, isTyping = true)
            }
        }
        typingIdleJob?.cancel()
        if (text.isBlank()) {
            viewModelScope.launch {
                pulseService.setTyping(convId, currentUserId, isTyping = false)
            }
        } else {
            typingIdleJob = viewModelScope.launch {
                delay(3500L)
                pulseService.setTyping(convId, currentUserId, isTyping = false)
            }
        }
    }

    fun sendInfoRequest(type: MergeMessageType) {
        val conv = _activeConversation.value ?: return
        val me = (myProfileState.value as? UiState.Success)?.data ?: return
        val otherUid = conv.otherParticipantId(currentUserId)
        if (otherUid.isBlank()) return

        val pendingExisting = _conversationMessages.value.firstOrNull {
            it.parsedType == type && it.requestStatus == "pending"
        }
        if (pendingExisting != null) {
            val ageMs = System.currentTimeMillis() - (pendingExisting.createdAt?.toDate()?.time ?: 0L)
            if (pendingExisting.senderId == currentUserId && ageMs >= 4000L) {
                resendInfoRequest(pendingExisting)
                _actionMessage.value = "Request re-sent"
            } else {
                _actionMessage.value = "A request is already pending."
            }
            return
        }
        if (!sendingInfoTypes.add(type)) return

        viewModelScope.launch {
            try {
                val res = pulseService.sendInfoRequest(conv.id, me, otherUid, type)
                if (res.isFailure) {
                    _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to send request"
                }
            } finally {
                sendingInfoTypes.remove(type)
            }
        }
    }

    fun resendInfoRequest(message: MergeMessage) {
        val conv = _activeConversation.value ?: return
        val otherUid = conv.otherParticipantId(currentUserId)
        if (otherUid.isBlank()) return
        viewModelScope.launch {
            val res = pulseService.resendInfoRequest(conv.id, message, otherUid)
            if (res.isFailure) {
                _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to resend request"
            }
        }
    }

    fun cancelInfoRequest(messageId: String) {
        viewModelScope.launch {
            pulseService.cancelInfoRequest(messageId)
        }
    }

    fun respondToInfoRequest(message: MergeMessage, accept: Boolean) {
        val convId = _activeConversationId.value ?: return
        val me = (myProfileState.value as? UiState.Success)?.data ?: return
        if (!respondingInfoIds.add(message.id)) return
        viewModelScope.launch {
            try {
                val res = pulseService.respondToInfoRequest(convId, message, me, accept)
                if (res.isFailure) {
                    _actionMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to respond"
                }
            } finally {
                respondingInfoIds.remove(message.id)
            }
        }
    }

    fun endCurrentMerge() {
        val conv = _activeConversation.value ?: return
        if (isEndingMerge) return
        isEndingMerge = true
        val convId = conv.id
        val pairKey = conv.pairKey

        // Cancel local listeners & timer first so we don't observe our own deletion as an error
        stopWatchingConversation()
        _navEvents.tryEmit(NimaNavEvent.ReturnToNearby("Merge ended"))

        viewModelScope.launch {
            val res = pulseService.endMerge(convId, currentUserId, pairKey)
            if (res.isFailure) {
                Log.w(TAG, "Cleanup warning during endMerge", res.exceptionOrNull())
            }
        }
    }

    private fun handleMergeExpired(conv: MergeConversation) {
        if (isEndingMerge) return
        isEndingMerge = true
        stopWatchingConversation()
        _navEvents.tryEmit(NimaNavEvent.ReturnToNearby("Merge timer expired"))
        viewModelScope.launch {
            pulseService.endMerge(conv.id, currentUserId, conv.pairKey)
        }
    }

    private fun leaveEndedMergeLocally(reason: String) {
        if (isEndingMerge) return
        isEndingMerge = true
        stopWatchingConversation()
        _navEvents.tryEmit(NimaNavEvent.ReturnToNearby(reason))
    }

    override fun onCleared() {
        super.onCleared()
        stopWatchingConversation()
    }

    private fun <T> unwrapStreamError(error: Throwable, fallback: String): UiState<T> {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, fallback, rootError)
        return UiState.Error(rootError.message ?: fallback)
    }

    private companion object {
        const val TAG = "NimaViewModel"
        const val STOP_TIMEOUT_MS = 5000L
    }
}
