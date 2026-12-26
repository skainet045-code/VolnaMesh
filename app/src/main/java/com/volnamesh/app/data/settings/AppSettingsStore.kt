package com.volnamesh.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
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

    val translateOutgoingToEnglish: Flow<Boolean> = context.volnaSettingsDataStore.data.map {
        it[KEY_TRANSLATE_OUTGOING_ENGLISH] ?: false
    }

    val batteryBeaconEnabled: Flow<Boolean> = context.volnaSettingsDataStore.data.map {
        it[KEY_BATTERY_BEACON_ENABLED] ?: false
    }

    suspend fun setAutoTranslateIncoming(enabled: Boolean) {
        context.volnaSettingsDataStore.edit { it[KEY_AUTO_TRANSLATE_INCOMING] = enabled }
    }

    suspend fun setTranslateOutgoingToEnglish(enabled: Boolean) {
        context.volnaSettingsDataStore.edit { it[KEY_TRANSLATE_OUTGOING_ENGLISH] = enabled }
    }

    suspend fun setBatteryBeaconEnabled(enabled: Boolean) {
        context.volnaSettingsDataStore.edit {
            it[KEY_BATTERY_BEACON_ENABLED] = enabled
            if (!enabled) it[KEY_BATTERY_BEACON_SENT] = false
        }
    }

    /**
     * Atomically claims the one-shot alarm for the current discharge cycle.
     * Re-arming requires charging and recovering to at least 10 percent.
     */
    suspend fun claimBatteryBeacon(percent: Int, charging: Boolean): Boolean {
        require(percent in 0..100)
        var claimed = false
        context.volnaSettingsDataStore.edit { preferences ->
            val enabled = preferences[KEY_BATTERY_BEACON_ENABLED] ?: false
            val alreadySent = preferences[KEY_BATTERY_BEACON_SENT] ?: false
            if (charging && percent >= BATTERY_REARM_PERCENT) {
                preferences[KEY_BATTERY_BEACON_SENT] = false
            } else if (enabled && !charging && percent <= BATTERY_TRIGGER_PERCENT && !alreadySent) {
                preferences[KEY_BATTERY_BEACON_SENT] = true
                claimed = true
            }
        }
        return claimed
    }

    companion object {
        const val BATTERY_TRIGGER_PERCENT = 5
        const val BATTERY_REARM_PERCENT = 10
        private val KEY_AUTO_TRANSLATE_INCOMING = booleanPreferencesKey("auto_translate_incoming")
        private val KEY_TRANSLATE_OUTGOING_ENGLISH = booleanPreferencesKey("translate_outgoing_english")
        private val KEY_BATTERY_BEACON_ENABLED = booleanPreferencesKey("battery_beacon_enabled")
        private val KEY_BATTERY_BEACON_SENT = booleanPreferencesKey("battery_beacon_sent")
    }
}
