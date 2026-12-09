package com.example.nearby

import android.content.Context
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import org.json.JSONObject

object NimaNfcPayloadStore {
    private const val PREFS_NAME = "nima_nfc_cache"
    private const val KEY_COMPACT_JSON = "compact_profile_json"

    // Custom proprietary AID for NIM Pulse tap: F0 4E 49 4D 41 50 31 ("NIMAP1")
    val AID_BYTES = byteArrayOf(
        0xF0.toByte(),
        0x4E.toByte(),
        0x49.toByte(),
        0x4D.toByte(),
        0x41.toByte(),
        0x50.toByte(),
        0x31.toByte(),
    )

    val SELECT_AID_APDU: ByteArray = byteArrayOf(
        0x00.toByte(),
        0xA4.toByte(),
        0x04.toByte(),
        0x00.toByte(),
        AID_BYTES.size.toByte(),
    ) + AID_BYTES + byteArrayOf(0x00.toByte())

    @Volatile
    private var cachedPayload: ByteArray = ByteArray(0)

    fun updateProfilePayload(
        context: Context,
        userId: String,
        nickname: String,
        age: Long?,
        gender: String?,
        vibeZone: String?,
        discoverable: Boolean,
        hiddenFromUids: List<String>,
    ) {
        val json = if (!discoverable || userId.isBlank() || nickname.isBlank()) {
            ""
        } else {
            JSONObject().apply {
                put("t", "nfc_profile")
                put("u", userId)
                put("n", nickname.take(24))
                if (age != null) put("a", age)
                if (!gender.isNullOrBlank()) put("g", gender.take(20))
                if (!vibeZone.isNullOrBlank()) put("v", vibeZone.take(24))
                if (hiddenFromUids.isNotEmpty()) {
                    put("h", hiddenFromUids.take(8).joinToString(","))
                }
            }.toString()
        }
        cachedPayload = json.toByteArray(Charsets.UTF_8)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COMPACT_JSON, json)
            .apply()
    }

    fun getPayloadBytes(context: Context): ByteArray {
        val current = cachedPayload
        if (current.isNotEmpty()) return current
        val stored = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COMPACT_JSON, "")
            .orEmpty()
        val bytes = stored.toByteArray(Charsets.UTF_8)
        cachedPayload = bytes
        return bytes
    }
}

class NimaHceService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (commandApdu == null || commandApdu.size < 5) {
            return STATUS_FILE_NOT_FOUND
        }

        // Check SELECT by AID (CLA=00, INS=A4, P1=04, P2=00)
        val isSelect = commandApdu[0] == 0x00.toByte() &&
            commandApdu[1] == 0xA4.toByte() &&
            commandApdu[2] == 0x04.toByte() &&
            commandApdu[3] == 0x00.toByte()

        if (!isSelect) {
            return STATUS_UNKNOWN_COMMAND
        }

        val payload = NimaNfcPayloadStore.getPayloadBytes(this)
        if (payload.isEmpty()) {
            return STATUS_FILE_NOT_FOUND
        }
        return payload + STATUS_OK
    }

    override fun onDeactivated(reason: Int) {
        // No active session state needed
    }

    private companion object {
        val STATUS_OK = byteArrayOf(0x90.toByte(), 0x00.toByte())
        val STATUS_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        val STATUS_UNKNOWN_COMMAND = byteArrayOf(0x6D.toByte(), 0x00.toByte())
    }
}
