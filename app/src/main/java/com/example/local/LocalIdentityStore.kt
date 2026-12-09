package com.example.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.nimaPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "nima_local_prefs"
)

enum class NimaEdition(val raw: String) {
    BASIC_OFFLINE("basic"),
    PLUS_CLOUD("plus");

    companion object {
        fun fromRaw(value: String?): NimaEdition =
            entries.firstOrNull { it.raw == value } ?: BASIC_OFFLINE
    }
}

class LocalIdentityStore(private val context: Context) {
    private val keyLocalUserId = stringPreferencesKey("local_user_id")
    private val keyEdition = stringPreferencesKey("nima_edition")

    val editionFlow: Flow<NimaEdition> = context.nimaPrefsDataStore.data.map { prefs ->
        NimaEdition.fromRaw(prefs[keyEdition])
    }

    suspend fun getOrCreateLocalUserId(): String {
        val current = context.nimaPrefsDataStore.data.first()[keyLocalUserId]
        if (!current.isNullOrBlank()) return current
        val generated = "nim_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        context.nimaPrefsDataStore.edit { prefs ->
            prefs[keyLocalUserId] = generated
        }
        return generated
    }

    suspend fun setEdition(edition: NimaEdition) {
        context.nimaPrefsDataStore.edit { prefs ->
            prefs[keyEdition] = edition.raw
        }
    }
}
