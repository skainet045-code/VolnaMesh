package com.volnamesh.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.volnamesh.app.core.nostr.DefaultNetworkConfig
import com.volnamesh.app.domain.power.BatteryTriggerPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

private val Context.volnaSettingsDataStore by preferencesDataStore(name = "volnamesh_settings")

@Singleton
class AppSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val autoTranslateIncoming: Flow<Boolean> = context.volnaSettingsDataStore.data.map {
        it[KEY_AUTO_TRANSLATE_INCOMING] ?: false
    }

    val translateOutgoingToPeerLanguage: Flow<Boolean> = context.volnaSettingsDataStore.data.map {
        it[KEY_TRANSLATE_OUTGOING_PEER_LANGUAGE]
            ?: it[KEY_TRANSLATE_OUTGOING_ENGLISH_LEGACY]
            ?: false
    }

    val batteryBeaconEnabled: Flow<Boolean> = context.volnaSettingsDataStore.data.map {
        it[KEY_BATTERY_BEACON_ENABLED] ?: false
    }

    /** Configured Nostr relays; absent preference preserves the built-in relay list. */
    val nostrRelays: Flow<List<String>> = context.volnaSettingsDataStore.data.map { preferences ->
        val stored = preferences[KEY_NOSTR_RELAYS] ?: return@map DefaultNetworkConfig.nostrRelays
        runCatching {
            val array = JSONArray(stored)
            (0 until array.length()).mapNotNull { index ->
                DefaultNetworkConfig.normalizeRelayUrl(array.optString(index))
            }.distinct()
        }.getOrElse { DefaultNetworkConfig.nostrRelays }
    }

    suspend fun setNostrRelays(relays: List<String>) {
        val normalized = relays.map { raw ->
            requireNotNull(DefaultNetworkConfig.normalizeRelayUrl(raw)) {
                "Некорректный адрес relay: $raw. Нужен URL вида wss://host"
            }
        }.distinct()
        val json = JSONArray().apply { normalized.forEach(::put) }.toString()
        context.volnaSettingsDataStore.edit { it[KEY_NOSTR_RELAYS] = json }
    }

    suspend fun setAutoTranslateIncoming(enabled: Boolean) {
        context.volnaSettingsDataStore.edit { it[KEY_AUTO_TRANSLATE_INCOMING] = enabled }
    }

    suspend fun setTranslateOutgoingToPeerLanguage(enabled: Boolean) {
        context.volnaSettingsDataStore.edit {
            it[KEY_TRANSLATE_OUTGOING_PEER_LANGUAGE] = enabled
            it.remove(KEY_TRANSLATE_OUTGOING_ENGLISH_LEGACY)
        }
    }

    suspend fun setBatteryBeaconEnabled(enabled: Boolean) {
        context.volnaSettingsDataStore.edit {
            it[KEY_BATTERY_BEACON_ENABLED] = enabled
            if (!enabled) {
                it[KEY_BATTERY_BEACON_SENT] = false
                it.remove(KEY_BATTERY_BEACON_PENDING_AT)
            }
        }
    }

    suspend fun claimBatteryBeacon(percent: Int, charging: Boolean): Boolean {
        require(percent in 0..100)
        var claimed = false
        val now = System.currentTimeMillis()
        context.volnaSettingsDataStore.edit { preferences ->
            val enabled = preferences[KEY_BATTERY_BEACON_ENABLED] ?: false
            val alreadySent = preferences[KEY_BATTERY_BEACON_SENT] ?: false
            val pendingSince = preferences[KEY_BATTERY_BEACON_PENDING_AT]
            if (BatteryTriggerPolicy.shouldRearm(percent, charging)) {
                preferences[KEY_BATTERY_BEACON_SENT] = false
                preferences.remove(KEY_BATTERY_BEACON_PENDING_AT)
            } else if (BatteryTriggerPolicy.shouldClaim(
                    enabled = enabled,
                    percent = percent,
                    charging = charging,
                    alreadySent = alreadySent,
                    pendingSinceEpochMillis = pendingSince,
                    nowEpochMillis = now
                )
            ) {
                preferences[KEY_BATTERY_BEACON_PENDING_AT] = now
                claimed = true
            }
        }
        return claimed
    }

    suspend fun completeBatteryBeacon() {
        context.volnaSettingsDataStore.edit { preferences ->
            preferences[KEY_BATTERY_BEACON_SENT] =
                preferences[KEY_BATTERY_BEACON_ENABLED] == true
            preferences.remove(KEY_BATTERY_BEACON_PENDING_AT)
        }
    }

    suspend fun releaseBatteryBeaconClaim() {
        context.volnaSettingsDataStore.edit { preferences ->
            preferences.remove(KEY_BATTERY_BEACON_PENDING_AT)
        }
    }

    companion object {
        private val KEY_AUTO_TRANSLATE_INCOMING = booleanPreferencesKey("auto_translate_incoming")
        private val KEY_TRANSLATE_OUTGOING_PEER_LANGUAGE = booleanPreferencesKey("translate_outgoing_peer_language")
        private val KEY_TRANSLATE_OUTGOING_ENGLISH_LEGACY = booleanPreferencesKey("translate_outgoing_english")
        private val KEY_BATTERY_BEACON_ENABLED = booleanPreferencesKey("battery_beacon_enabled")
        private val KEY_BATTERY_BEACON_SENT = booleanPreferencesKey("battery_beacon_sent")
        private val KEY_BATTERY_BEACON_PENDING_AT = longPreferencesKey("battery_beacon_pending_at")
        private val KEY_NOSTR_RELAYS = stringPreferencesKey("nostr_relays")
    }
}
