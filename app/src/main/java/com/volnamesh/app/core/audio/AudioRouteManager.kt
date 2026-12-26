package com.volnamesh.app.core.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class AudioRouteState(
    val preference: AudioRoutePreference = AudioRoutePreference.AUTO,
    val selectedDevice: AudioRouteDevice? = null,
    val label: String = "Автовыбор",
    val headsetAvailable: Boolean = false
)

@Singleton
class AudioRouteManager @Inject constructor(
    @ApplicationContext context: Context
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val previousMode = audioManager.mode
    private val mutableState = MutableStateFlow(
        AudioRouteState(preference = readPreference(), label = readPreference().displayName)
    )
    val state: StateFlow<AudioRouteState> = mutableState.asStateFlow()

    @Volatile private var started = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            applyRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            applyRoute()
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        applyRoute()
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.stopBluetoothSco() }
            @Suppress("DEPRECATION")
            runCatching { audioManager.isBluetoothScoOn = false }
            @Suppress("DEPRECATION")
            runCatching { audioManager.isSpeakerphoneOn = false }
        }
        audioManager.mode = previousMode
    }

    fun setPreference(preference: AudioRoutePreference) {
        preferences.edit().putString(KEY_ROUTE_PREFERENCE, preference.name).apply()
        mutableState.value = mutableState.value.copy(
            preference = preference,
            label = preference.displayName
        )
        applyRoute()
    }

    fun toggleSpeakerHeadset() {
        val next = if (mutableState.value.selectedDevice == AudioRouteDevice.BUILT_IN_SPEAKER) {
            AudioRoutePreference.HEADSET
        } else {
            AudioRoutePreference.SPEAKER
        }
        setPreference(next)
    }

    @Synchronized
    private fun applyRoute() {
        val devices = availableDevices()
        val availableTypes = devices.mapNotNullTo(mutableSetOf()) { it.routeType() }
        val preference = mutableState.value.preference
        var selected = AudioRoutePolicy.choose(preference, availableTypes)

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val target = devices.firstOrNull { it.routeType() == selected }
            val applied = target != null && runCatching {
                audioManager.setCommunicationDevice(target)
            }.getOrDefault(false)
            if (!applied && selected != AudioRouteDevice.BUILT_IN_SPEAKER) {
                val speaker = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                selected = if (speaker != null && runCatching {
                    audioManager.setCommunicationDevice(speaker)
                }.getOrDefault(false)) AudioRouteDevice.BUILT_IN_SPEAKER else null
            }
        } else {
            applyLegacyRoute(selected)
        }

        val headsetAvailable = availableTypes.any { it != AudioRouteDevice.BUILT_IN_SPEAKER }
        mutableState.value = AudioRouteState(
            preference = preference,
            selectedDevice = selected,
            label = selected?.displayName ?: "Маршрут недоступен",
            headsetAvailable = headsetAvailable
        )
    }

    private fun applyLegacyRoute(selected: AudioRouteDevice?) {
        when (selected) {
            AudioRouteDevice.BLUETOOTH_SCO -> {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
                @Suppress("DEPRECATION")
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
            }
            AudioRouteDevice.BUILT_IN_SPEAKER -> {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            }
            AudioRouteDevice.BLUETOOTH_LE,
            AudioRouteDevice.WIRED_HEADSET,
            AudioRouteDevice.WIRED_HEADPHONES,
            AudioRouteDevice.USB_HEADSET -> {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
            null -> Unit
        }
    }

    private fun availableDevices(): List<AudioDeviceInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices
        } else {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }

    private fun readPreference(): AudioRoutePreference =
        preferences.getString(KEY_ROUTE_PREFERENCE, null)
            ?.let { runCatching { AudioRoutePreference.valueOf(it) }.getOrNull() }
            ?: AudioRoutePreference.AUTO

    private fun AudioDeviceInfo.routeType(): AudioRouteDevice? = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioRouteDevice.BLUETOOTH_SCO
        AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioRouteDevice.BLUETOOTH_LE
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioRouteDevice.WIRED_HEADSET
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> AudioRouteDevice.WIRED_HEADPHONES
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE -> AudioRouteDevice.USB_HEADSET
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRouteDevice.BUILT_IN_SPEAKER
        else -> null
    }

    private companion object {
        const val PREFERENCES_NAME = "volnamesh_audio_route"
        const val KEY_ROUTE_PREFERENCE = "route_preference"
    }
}

private val AudioRoutePreference.displayName: String
    get() = when (this) {
        AudioRoutePreference.AUTO -> "Автовыбор"
        AudioRoutePreference.SPEAKER -> "Динамик"
        AudioRoutePreference.HEADSET -> "Гарнитура"
    }

private val AudioRouteDevice.displayName: String
    get() = when (this) {
        AudioRouteDevice.BLUETOOTH_LE -> "Bluetooth LE Audio"
        AudioRouteDevice.BLUETOOTH_SCO -> "Bluetooth гарнитура"
        AudioRouteDevice.WIRED_HEADSET -> "Проводная гарнитура"
        AudioRouteDevice.WIRED_HEADPHONES -> "Проводные наушники"
        AudioRouteDevice.USB_HEADSET -> "USB-гарнитура"
        AudioRouteDevice.BUILT_IN_SPEAKER -> "Громкий динамик"
    }
