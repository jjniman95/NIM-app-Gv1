package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class PulseProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val nickname: String = "",
    val bio: String? = null,
    val age: Long? = null,
    val gender: String? = null,
    val interests: List<String> = emptyList(),
    val avatarPreset: String = AvatarPresets.NEBULA,
    val avatarBase64: String? = null,
    val vibeZone: String? = null,
    val discoverable: Boolean = false,
    val hiddenFromUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SocialInvolvement(
    @DocumentId val id: String = "",
    val userId: String = "",
    val instagram: String? = null,
    val xHandle: String? = null,
    val linkedin: String? = null,
    val phone: String? = null,
    val note: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun hasAnyDetails(): Boolean =
        !instagram.isNullOrBlank() ||
            !xHandle.isNullOrBlank() ||
            !linkedin.isNullOrBlank() ||
            !phone.isNullOrBlank() ||
            !note.isNullOrBlank()
}

enum class HiRequestStatus(val raw: String) {
    PENDING("pending"),
    ACCEPTED("accepted"),
    DECLINED("declined"),
    MISSED("missed"),
    BANNED("banned");

    companion object {
        fun fromRaw(value: String?): HiRequestStatus =
            entries.firstOrNull { it.raw == value } ?: PENDING
    }
}

@Keep
@IgnoreExtraProperties
data class HiRequest(
    @DocumentId val id: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val participants: List<String> = emptyList(),
    val pairKey: String = "",
    val senderNickname: String = "",
    val receiverNickname: String = "",
    val senderAvatarPreset: String = AvatarPresets.NEBULA,
    val receiverAvatarPreset: String = AvatarPresets.SOLARIS,
    val status: String = HiRequestStatus.PENDING.raw,
    val conversationId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedStatus: HiRequestStatus
        get() = HiRequestStatus.fromRaw(status)

    fun elapsedMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val createdMs = createdAt?.toDate()?.time ?: return 0L
        return (nowMillis - createdMs).coerceAtLeast(0L)
    }

    fun banElapsedMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val banMs = (updatedAt ?: createdAt)?.toDate()?.time ?: return 0L
        return (nowMillis - banMs).coerceAtLeast(0L)
    }

    fun banRemainingMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        if (parsedStatus != HiRequestStatus.BANNED) return 0L
        return (NimaConstants.BAN_DURATION_MS - banElapsedMillis(nowMillis)).coerceAtLeast(0L)
    }
}

enum class MergeStatus(val raw: String) {
    ACTIVE("active"),
    ENDED("ended");

    companion object {
        fun fromRaw(value: String?): MergeStatus =
            entries.firstOrNull { it.raw == value } ?: ACTIVE
    }
}

@Keep
@IgnoreExtraProperties
data class MergeConversation(
    @DocumentId val id: String = "",
    val pairKey: String = "",
    val participants: List<String> = emptyList(),
    val participantNames: Map<String, String> = emptyMap(),
    val participantAvatars: Map<String, String> = emptyMap(),
    val status: String = MergeStatus.ACTIVE.raw,
    val endedBy: String? = null,
    val lastMessageText: String? = null,
    val lastMessageSenderId: String? = null,
    @ServerTimestamp val lastActivityAt: Timestamp? = null,
    val unreadBy: Map<String, Long> = emptyMap(),
    val typingUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedStatus: MergeStatus
        get() = MergeStatus.fromRaw(status)

    fun otherParticipantId(myUid: String): String =
        participants.firstOrNull { it != myUid } ?: ""

    fun partnerName(myUid: String): String {
        val other = otherParticipantId(myUid)
        return participantNames[other]?.takeIf { it.isNotBlank() } ?: "Pulse"
    }

    fun partnerAvatar(myUid: String): String {
        val other = otherParticipantId(myUid)
        return participantAvatars[other]?.takeIf { it.isNotBlank() } ?: AvatarPresets.NEBULA
    }

    fun unreadCountFor(myUid: String): Long = unreadBy[myUid] ?: 0L

    fun isPartnerTyping(myUid: String): Boolean {
        val other = otherParticipantId(myUid)
        return other.isNotBlank() && typingUids.contains(other)
    }

    fun remainingMillis(
        durationMs: Long = MERGE_DURATION_MS,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long {
        val activityMs = (lastActivityAt ?: createdAt)?.toDate()?.time ?: return durationMs
        val elapsed = (nowMillis - activityMs).coerceAtLeast(0L)
        return (durationMs - elapsed).coerceAtLeast(0L)
    }

    companion object {
        const val MERGE_DURATION_MS = 10 * 60 * 1000L
    }
}

enum class MergeMessageType(val raw: String) {
    TEXT("text"),
    ABOUT_REQUEST("about_request"),
    ABOUT_SHARED("about_shared"),
    SOCIAL_REQUEST("social_request"),
    SOCIAL_SHARED("social_shared"),
    SYSTEM("system");

    companion object {
        fun fromRaw(value: String?): MergeMessageType =
            entries.firstOrNull { it.raw == value } ?: TEXT
    }
}

enum class InfoRequestStatus(val raw: String) {
    PENDING("pending"),
    ACCEPTED("accepted"),
    DECLINED("declined");

    companion object {
        fun fromRaw(value: String?): InfoRequestStatus =
            entries.firstOrNull { it.raw == value } ?: PENDING
    }
}

@Keep
@IgnoreExtraProperties
data class MergeMessage(
    @DocumentId val id: String = "",
    val conversationId: String = "",
    val participants: List<String> = emptyList(),
    val senderId: String = "",
    val senderNickname: String = "",
    val type: String = MergeMessageType.TEXT.raw,
    val text: String? = null,
    val requestStatus: String? = null,
    val seenBy: List<String> = emptyList(),
    val sharedProfile: Map<String, Any?>? = null,
    val sharedSocial: Map<String, Any?>? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedType: MergeMessageType
        get() = MergeMessageType.fromRaw(type)

    val parsedRequestStatus: InfoRequestStatus
        get() = InfoRequestStatus.fromRaw(requestStatus)
}

data class SharedAboutCardData(
    val nickname: String,
    val bio: String?,
    val age: Int?,
    val gender: String?,
    val interests: List<String>,
    val avatarPreset: String,
    val avatarBase64: String?,
) {
    companion object {
        fun fromMap(map: Map<String, Any?>?): SharedAboutCardData? {
            if (map == null) return null
            val nickname = (map["nickname"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val bio = (map["bio"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val age = (map["age"] as? Number)?.toInt()?.takeIf { it in 14..120 }
            val gender = (map["gender"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val rawInterests = (map["interests"] as? List<*>)?.mapNotNull {
                (it as? String)?.trim()?.takeIf { tag -> tag.isNotEmpty() }
            } ?: emptyList()
            val avatarPreset = (map["avatarPreset"] as? String)?.takeIf { it.isNotBlank() } ?: AvatarPresets.NEBULA
            val avatarBase64 = (map["avatarBase64"] as? String)?.takeIf { it.isNotBlank() }
            return SharedAboutCardData(
                nickname = nickname,
                bio = bio,
                age = age,
                gender = gender,
                interests = rawInterests,
                avatarPreset = avatarPreset,
                avatarBase64 = avatarBase64,
            )
        }
    }
}

data class SharedSocialCardData(
    val instagram: String?,
    val xHandle: String?,
    val linkedin: String?,
    val phone: String?,
    val note: String?,
) {
    fun hasAnyField(): Boolean =
        !instagram.isNullOrBlank() ||
            !xHandle.isNullOrBlank() ||
            !linkedin.isNullOrBlank() ||
            !phone.isNullOrBlank() ||
            !note.isNullOrBlank()

    companion object {
        fun fromMap(map: Map<String, Any?>?): SharedSocialCardData? {
            if (map == null) return null
            val data = SharedSocialCardData(
                instagram = (map["instagram"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                xHandle = (map["xHandle"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                linkedin = (map["linkedin"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                phone = (map["phone"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                note = (map["note"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
            )
            return if (data.hasAnyField()) data else null
        }
    }
}

sealed interface MergeWatchEvent {
    data class Active(val conversation: MergeConversation) : MergeWatchEvent
    data object Ended : MergeWatchEvent
}

object AvatarPresets {
    const val NEBULA = "nebula"
    const val SOLARIS = "solaris"
    const val PHOTO = "photo"
    val curatedOptions = listOf(NEBULA, SOLARIS)
}

object NimaConstants {
    const val HI_POPUP_VISIBLE_MS = 60_000L
    const val HI_MISSED_AFTER_MS = 120_000L
    const val HI_DELETE_AFTER_MS = 600_000L
    const val SILENCE_DURATION_MS = 5 * 60 * 1000L
    const val BAN_DURATION_MS = 10 * 60 * 1000L
    const val MERGE_DURATION_MS = 10 * 60 * 1000L

    fun buildPairKey(uidA: String, uidB: String): String =
        listOf(uidA, uidB).sorted().joinToString("_")
}
