package com.volnamesh.app.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.meshSettingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "volnamesh_mesh_settings")

/**
 * Persistent anonymous MQTT client identity and Bridge Mode preference.
 * The 8-byte node ID itself remains derived from the Android Keystore identity
 * in NodeIdentityStore; this store does not collect phone/account identifiers.
 */
class MqttIdentityStore(context: Context) {
    private val dataStore = context.applicationContext.meshSettingsDataStore
    private val identityMutex = Mutex()

    val bridgeEnabled: Flow<Boolean> = dataStore.data
        .map { preferences -> preferences[BRIDGE_ENABLED] ?: true }
        .distinctUntilChanged()

    suspend fun getOrCreateSenderId(keystoreDerivedSenderId: String): String = identityMutex.withLock {
        val validated = MqttIdentityFactory.validateSenderId(keystoreDerivedSenderId)
        var result: String? = null
        dataStore.edit { preferences ->
            val saved = preferences[SENDER_ID]
            result = saved?.takeIf { it == validated && runCatching { MqttIdentityFactory.validateSenderId(it) }.isSuccess }
                ?: validated.also { preferences[SENDER_ID] = it }
        }
        requireNotNull(result)
    }

    suspend fun getOrCreateClientId(): String = identityMutex.withLock {
        var result: String? = null
        dataStore.edit { preferences ->
            val saved = preferences[MQTT_CLIENT_ID]
            result = saved?.takeIf(::isValidClientId)
                ?: MqttIdentityFactory.newClientId().also { preferences[MQTT_CLIENT_ID] = it }
        }
        requireNotNull(result)
    }

    suspend fun setBridgeEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[BRIDGE_ENABLED] = enabled }
    }

    private fun isValidClientId(value: String): Boolean =
        value.matches(Regex("volna_[0-9a-f]{17}"))

    private companion object {
        val SENDER_ID = stringPreferencesKey("sender_id")
        val MQTT_CLIENT_ID = stringPreferencesKey("mqtt_client_id")
        val BRIDGE_ENABLED = booleanPreferencesKey("bridge_enabled")
    }
}
