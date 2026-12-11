package com.example.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.model.HiRequest
import com.example.model.MergeConversation
import com.example.model.MergeMessage
import com.example.model.PulseProfile
import com.example.model.SocialInvolvement
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

@Entity(tableName = "local_profile")
data class LocalProfileEntity(
    @PrimaryKey val userId: String,
    val nickname: String,
    val bio: String?,
    val age: Long?,
    val gender: String?,
    val interestsJson: String,
    val avatarPreset: String,
    val avatarBase64: String?,
    val vibeZone: String?,
    val discoverable: Boolean,
    val hiddenFromUidsJson: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "local_social")
data class LocalSocialEntity(
    @PrimaryKey val userId: String,
    val instagram: String?,
    val xHandle: String?,
    val linkedin: String?,
    val phone: String?,
    val note: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "local_peers")
data class LocalPeerEntity(
    @PrimaryKey val userId: String,
    val nickname: String,
    val bio: String?,
    val age: Long?,
    val gender: String?,
    val interestsJson: String,
    val avatarPreset: String,
    val avatarBase64: String?,
    val vibeZone: String?,
    val discoverable: Boolean,
    val hiddenFromUidsJson: String,
    val transportSource: String,
    val endpointInfo: String?,
    val lastSeenMs: Long,
)

@Entity(tableName = "local_hi_requests")
data class LocalHiRequestEntity(
    @PrimaryKey val id: String,
    val senderId: String,
    val receiverId: String,
    val participantsJson: String,
    val pairKey: String,
    val senderNickname: String,
    val receiverNickname: String,
    val senderAvatarPreset: String,
    val receiverAvatarPreset: String,
    val status: String,
    val conversationId: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "local_conversations")
data class LocalConversationEntity(
    @PrimaryKey val id: String,
    val pairKey: String,
    val participantsJson: String,
    val participantNamesJson: String,
    val participantAvatarsJson: String,
    val status: String,
    val endedBy: String?,
    val lastMessageText: String?,
    val lastMessageSenderId: String?,
    val lastActivityAtMs: Long,
    val unreadByJson: String,
    val typingUidsJson: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "local_messages")
data class LocalMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val participantsJson: String,
    val senderId: String,
    val senderNickname: String,
    val type: String,
    val text: String?,
    val requestStatus: String?,
    val seenByJson: String,
    val sharedProfileJson: String?,
    val sharedSocialJson: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Dao
interface NimaLocalDao {
    @Query("SELECT * FROM local_profile WHERE userId = :uid LIMIT 1")
    fun observeProfile(uid: String): Flow<LocalProfileEntity?>

    @Query("SELECT * FROM local_profile WHERE userId = :uid LIMIT 1")
    suspend fun getProfile(uid: String): LocalProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(entity: LocalProfileEntity)

    @Query("UPDATE local_profile SET discoverable = 0")
    suspend fun clearAllDiscoverable()

    @Query("SELECT * FROM local_social WHERE userId = :uid LIMIT 1")
    fun observeSocial(uid: String): Flow<LocalSocialEntity?>

    @Query("SELECT * FROM local_social WHERE userId = :uid LIMIT 1")
    suspend fun getSocial(uid: String): LocalSocialEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSocial(entity: LocalSocialEntity)

    @Query("SELECT * FROM local_peers WHERE discoverable = 1 ORDER BY userId ASC")
    fun observeDiscoverablePeers(): Flow<List<LocalPeerEntity>>

    @Query("SELECT * FROM local_peers WHERE userId = :uid LIMIT 1")
    suspend fun getPeer(uid: String): LocalPeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(entity: LocalPeerEntity)

    @Query("DELETE FROM local_peers WHERE lastSeenMs < :cutoffMs")
    suspend fun deleteStalePeers(cutoffMs: Long)

    @Query("DELETE FROM local_peers")
    suspend fun deleteAllPeers()

    @Query("SELECT * FROM local_hi_requests ORDER BY createdAtMs DESC")
    fun observeHiRequests(): Flow<List<LocalHiRequestEntity>>

    @Query("SELECT * FROM local_hi_requests WHERE pairKey = :pairKey")
    suspend fun getHiRequestsForPair(pairKey: String): List<LocalHiRequestEntity>

    @Query("SELECT * FROM local_hi_requests")
    suspend fun getAllHiRequestsOnce(): List<LocalHiRequestEntity>

    @Query("SELECT * FROM local_hi_requests WHERE id = :id LIMIT 1")
    suspend fun getHiRequestById(id: String): LocalHiRequestEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHiRequest(entity: LocalHiRequestEntity)

    @Query("DELETE FROM local_hi_requests WHERE id = :id")
    suspend fun deleteHiRequestById(id: String)

    @Query("DELETE FROM local_hi_requests WHERE pairKey = :pairKey")
    suspend fun deleteHiRequestsByPairKey(pairKey: String)

    @Query("SELECT * FROM local_conversations ORDER BY lastActivityAtMs DESC")
    fun observeConversations(): Flow<List<LocalConversationEntity>>

    @Query("SELECT * FROM local_conversations WHERE id = :id LIMIT 1")
    fun observeConversation(id: String): Flow<LocalConversationEntity?>

    @Query("SELECT * FROM local_conversations WHERE id = :id LIMIT 1")
    suspend fun getConversation(id: String): LocalConversationEntity?

    @Query("SELECT * FROM local_conversations WHERE pairKey = :pairKey AND status = 'active' LIMIT 1")
    suspend fun getActiveConversationByPair(pairKey: String): LocalConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversation(entity: LocalConversationEntity)

    @Query("DELETE FROM local_conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("SELECT * FROM local_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
    fun observeMessages(conversationId: String): Flow<List<LocalMessageEntity>>

    @Query("SELECT * FROM local_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
    suspend fun getMessagesForConversationOnce(conversationId: String): List<LocalMessageEntity>

    @Query("SELECT * FROM local_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): LocalMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(entity: LocalMessageEntity)

    @Query("DELETE FROM local_messages WHERE id = :id")
    suspend fun deleteMessageById(id: String)

    @Query("DELETE FROM local_messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: String)
}

@Database(
    entities = [
        LocalProfileEntity::class,
        LocalSocialEntity::class,
        LocalPeerEntity::class,
        LocalHiRequestEntity::class,
        LocalConversationEntity::class,
        LocalMessageEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class NimaLocalDatabase : RoomDatabase() {
    abstract fun dao(): NimaLocalDao

    companion object {
        @Volatile
        private var instance: NimaLocalDatabase? = null

        fun getInstance(context: Context): NimaLocalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NimaLocalDatabase::class.java,
                    "nima_offline.db"
                ).build().also { instance = it }
            }
        }
    }
}

internal object LocalJsonMapper {
    fun encodeStringList(list: List<String>): String =
        JSONArray(list).toString()

    fun decodeStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i)?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeStringMap(map: Map<String, String>): String =
        JSONObject(map).toString()

    fun decodeStringMap(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    put(key, obj.optString(key, ""))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun encodeLongMap(map: Map<String, Long>): String =
        JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }.toString()

    fun decodeLongMap(json: String?): Map<String, Long> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    put(key, obj.optLong(key, 0L))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun encodeAnyMap(map: Map<String, Any?>?): String? {
        if (map == null) return null
        return JSONObject().apply {
            map.forEach { (k, v) ->
                when (v) {
                    is List<*> -> put(k, JSONArray(v))
                    null -> Unit
                    else -> put(k, v)
                }
            }
        }.toString()
    }

    fun decodeAnyMap(json: String?): Map<String, Any?>? {
        if (json.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    val raw = obj.opt(key)
                    val value: Any? = when (raw) {
                        JSONObject.NULL -> null
                        is JSONArray -> buildList {
                            for (i in 0 until raw.length()) {
                                add(raw.opt(i))
                            }
                        }
                        else -> raw
                    }
                    put(key, value)
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}

fun LocalProfileEntity.toModel(): PulseProfile = PulseProfile(
    id = userId,
    userId = userId,
    nickname = nickname,
    bio = bio,
    age = age,
    gender = gender,
    interests = LocalJsonMapper.decodeStringList(interestsJson),
    avatarPreset = avatarPreset,
    avatarBase64 = avatarBase64,
    vibeZone = vibeZone,
    discoverable = discoverable,
    hiddenFromUids = LocalJsonMapper.decodeStringList(hiddenFromUidsJson),
    createdAt = Timestamp(Date(createdAtMs)),
    updatedAt = Timestamp(Date(updatedAtMs)),
)

fun LocalPeerEntity.toModel(): PulseProfile = PulseProfile(
    id = userId,
    userId = userId,
    nickname = nickname,
    bio = bio,
    age = age,
    gender = gender,
    interests = LocalJsonMapper.decodeStringList(interestsJson),
    avatarPreset = avatarPreset,
    avatarBase64 = avatarBase64,
    vibeZone = vibeZone,
    discoverable = discoverable,
    hiddenFromUids = LocalJsonMapper.decodeStringList(hiddenFromUidsJson),
    createdAt = Timestamp(Date(lastSeenMs)),
    updatedAt = Timestamp(Date(lastSeenMs)),
)

fun LocalSocialEntity.toModel(): SocialInvolvement = SocialInvolvement(
    id = "social",
    userId = userId,
    instagram = instagram,
    xHandle = xHandle,
    linkedin = linkedin,
    phone = phone,
    note = note,
    createdAt = Timestamp(Date(createdAtMs)),
    updatedAt = Timestamp(Date(updatedAtMs)),
)

fun LocalHiRequestEntity.toModel(): HiRequest = HiRequest(
    id = id,
    senderId = senderId,
    receiverId = receiverId,
    participants = LocalJsonMapper.decodeStringList(participantsJson),
    pairKey = pairKey,
    senderNickname = senderNickname,
    receiverNickname = receiverNickname,
    senderAvatarPreset = senderAvatarPreset,
    receiverAvatarPreset = receiverAvatarPreset,
    status = status,
    conversationId = conversationId,
    createdAt = Timestamp(Date(createdAtMs)),
    updatedAt = Timestamp(Date(updatedAtMs)),
)

fun LocalConversationEntity.toModel(): MergeConversation = MergeConversation(
    id = id,
    pairKey = pairKey,
    participants = LocalJsonMapper.decodeStringList(participantsJson),
    participantNames = LocalJsonMapper.decodeStringMap(participantNamesJson),
    participantAvatars = LocalJsonMapper.decodeStringMap(participantAvatarsJson),
    status = status,
    endedBy = endedBy,
    lastMessageText = lastMessageText,
    lastMessageSenderId = lastMessageSenderId,
    lastActivityAt = Timestamp(Date(lastActivityAtMs)),
    unreadBy = LocalJsonMapper.decodeLongMap(unreadByJson),
    typingUids = LocalJsonMapper.decodeStringList(typingUidsJson),
    createdAt = Timestamp(Date(createdAtMs)),
    updatedAt = Timestamp(Date(updatedAtMs)),
)

fun LocalMessageEntity.toModel(): MergeMessage = MergeMessage(
    id = id,
    conversationId = conversationId,
    participants = LocalJsonMapper.decodeStringList(participantsJson),
    senderId = senderId,
    senderNickname = senderNickname,
    type = type,
    text = text,
    requestStatus = requestStatus,
    seenBy = LocalJsonMapper.decodeStringList(seenByJson),
    sharedProfile = LocalJsonMapper.decodeAnyMap(sharedProfileJson),
    sharedSocial = LocalJsonMapper.decodeAnyMap(sharedSocialJson),
    createdAt = Timestamp(Date(createdAtMs)),
    updatedAt = Timestamp(Date(updatedAtMs)),
)
