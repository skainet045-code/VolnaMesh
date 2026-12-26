package com.volnamesh.app.data.audio

import android.content.Context
import android.view.KeyEvent
import com.volnamesh.app.domain.audio.HardwarePttKeyPolicy
import com.volnamesh.app.domain.audio.PttHardwareKey
import com.volnamesh.app.domain.audio.PttKeyAction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class HardwarePttEvent(val action: PttKeyAction)

@Singleton
class HardwarePttController @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val keyPolicy = HardwarePttKeyPolicy()
    private val mutableVolumePttEnabled = MutableStateFlow(
        preferences.getBoolean(KEY_VOLUME_PTT_ENABLED, true)
    )
    val volumePttEnabled: StateFlow<Boolean> = mutableVolumePttEnabled.asStateFlow()

    private val mutableEvents = MutableSharedFlow<HardwarePttEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<HardwarePttEvent> = mutableEvents.asSharedFlow()

    fun setVolumePttEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_VOLUME_PTT_ENABLED, enabled).apply()
        mutableVolumePttEnabled.value = enabled
        if (!enabled) releaseActivePress()
    }

    /**
     * Returns true when the key belongs to the PTT controls and should be consumed.
     * Volume keys are consumed only when their preference is enabled; headset media
     * keys remain independent of that preference.
     */
    @Synchronized
    fun handleKeyEvent(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> PttHardwareKey.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> PttHardwareKey.VOLUME_DOWN
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> PttHardwareKey.HEADSET
            else -> return false
        }
        if ((key == PttHardwareKey.VOLUME_UP || key == PttHardwareKey.VOLUME_DOWN) &&
            !mutableVolumePttEnabled.value
        ) return false

        val transition = keyPolicy.onKey(key, action, repeatCount)
        if (transition != null) mutableEvents.tryEmit(HardwarePttEvent(transition))
        return action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP
    }

    @Synchronized
    fun releaseActivePress() {
        if (keyPolicy.reset() == PttKeyAction.STOP) {
            mutableEvents.tryEmit(HardwarePttEvent(PttKeyAction.STOP))
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "volnamesh_hardware_ptt"
        const val KEY_VOLUME_PTT_ENABLED = "volume_ptt_enabled"
    }
}
