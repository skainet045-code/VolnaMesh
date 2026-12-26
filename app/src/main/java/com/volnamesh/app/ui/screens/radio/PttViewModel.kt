package com.volnamesh.app.ui.screens.radio

import androidx.lifecycle.ViewModel
import com.volnamesh.app.data.audio.HardwarePttController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class PttViewModel @Inject constructor(
    private val hardwarePttController: HardwarePttController
) : ViewModel() {
    val volumePttEnabled: StateFlow<Boolean> = hardwarePttController.volumePttEnabled

    fun setVolumePttEnabled(enabled: Boolean) {
        hardwarePttController.setVolumePttEnabled(enabled)
    }

    fun onHardwareKeyEvent(keyCode: Int, action: Int, repeatCount: Int): Boolean =
        hardwarePttController.handleKeyEvent(keyCode, action, repeatCount)

    fun releaseActivePress() {
        hardwarePttController.releaseActivePress()
    }
}
