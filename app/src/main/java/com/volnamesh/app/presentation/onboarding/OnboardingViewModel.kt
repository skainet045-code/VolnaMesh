package com.volnamesh.app.presentation.onboarding

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OnboardingUiState(
    val permissionStates: Map<PermissionFeature, Boolean> = emptyMap(),
    val isIgnoringBatteryOptimizations: Boolean = false
)

@HiltViewModel
class OnboardingViewModel @Inject constructor() : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState = _uiState.asStateFlow()

    fun updatePermissionStates(
        permissionStates: Map<PermissionFeature, Boolean>,
        isIgnoringBatteryOptimizations: Boolean
    ) {
        _uiState.update {
            it.copy(
                permissionStates = permissionStates,
                isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
            )
        }
    }
}
