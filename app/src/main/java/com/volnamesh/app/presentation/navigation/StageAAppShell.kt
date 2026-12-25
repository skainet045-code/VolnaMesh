package com.volnamesh.app.presentation.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.presentation.components.LiveStatusHeader
import com.volnamesh.app.presentation.components.MainTab
import com.volnamesh.app.presentation.components.NavigationCapsule
import com.volnamesh.app.presentation.ptt.PttViewModel
import com.volnamesh.app.presentation.ptt.RadioScreen
import com.volnamesh.app.presentation.radar.RadarScreen
import com.volnamesh.app.presentation.radar.RadarViewModel

@Composable
fun StageAAppShell(
    pttViewModel: PttViewModel,
    radarViewModel: RadarViewModel,
    hasMicrophonePermission: Boolean,
    hasLocationPermission: Boolean,
    onRequestMicrophonePermission: () -> Unit,
    onRequestLocationPermission: () -> Unit
) {
    val radioState by pttViewModel.uiState.collectAsStateWithLifecycle()
    val radarState by radarViewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.RADIO) }

    LaunchedEffect(selectedTab, hasLocationPermission) {
        if (selectedTab == MainTab.RADAR) {
            radarViewModel.startSensors(hasLocationPermission)
        } else {
            radarViewModel.stopSensors()
        }
    }

    // Incoming authenticated SOS is also a navigation event: bring the rescue compass forward.
    LaunchedEffect(radarState.latestSos?.packetId) {
        if (radarState.latestSos != null) selectedTab = MainTab.RADAR
    }

    DisposableEffect(Unit) {
        onDispose { radarViewModel.stopSensors() }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            LiveStatusHeader(
                networkMode = radioState.networkMode,
                nearbyNodes = radioState.nearbyNodeCount,
                longRangeEnabled = radioState.longRangeEnabled,
                onLongRangeChanged = pttViewModel::setLongRangeEnabled
            )

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    MainTab.RADIO -> RadioScreen(
                        state = radioState,
                        viewModel = pttViewModel,
                        hasMicrophonePermission = hasMicrophonePermission,
                        onRequestMicrophonePermission = onRequestMicrophonePermission
                    )
                    MainTab.RADAR -> RadarScreen(
                        state = radarState,
                        viewModel = radarViewModel,
                        selectedChannelId = radioState.selectedChannelId,
                        hasLocationPermission = hasLocationPermission,
                        onRequestLocationPermission = onRequestLocationPermission
                    )
                }
            }

            NavigationCapsule(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it }
            )
        }
    }
}
