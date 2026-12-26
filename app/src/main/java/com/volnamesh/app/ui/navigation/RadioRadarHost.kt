package com.volnamesh.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.ui.components.LiveStatusHeader
import com.volnamesh.app.ui.components.NavigationCapsule
import com.volnamesh.app.ui.components.RadioRadarDestination
import com.volnamesh.app.ui.screens.radio.RadioScreen
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.screens.radar.RadarScreen
import com.volnamesh.app.ui.screens.radar.RadarViewModel
import com.volnamesh.app.ui.theme.VolnaTheme

@Composable
fun RadioRadarHost(
    radioViewModel: RadioViewModel,
    radarViewModel: RadarViewModel,
    modifier: Modifier = Modifier
) {
    val radio by radioViewModel.uiState.collectAsStateWithLifecycle()
    val radar by radarViewModel.uiState.collectAsStateWithLifecycle()
    var destination by remember { mutableStateOf(RadioRadarDestination.RADIO) }

    LaunchedEffect(radar.incomingSos?.senderNodeId) {
        if (radar.incomingSos != null) destination = RadioRadarDestination.RADAR
    }

    VolnaTheme {
        Column(
            modifier = modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LiveStatusHeader(
                networkMode = radio.networkMode,
                nearbyPeerCount = radio.nearbyPeerCount,
                longRangeEnabled = radio.longRangeEnabled,
                codedPhySupported = radio.codedPhySupported && radio.extendedAdvertisingSupported,
                actualPhy = radio.actualPhy,
                onLongRangeChange = radioViewModel::setLongRangeEnabled,
                bridgeEnabled = radio.bridgeEnabled,
                onBridgeChange = radioViewModel::setBridgeEnabled
            )
            when (destination) {
                RadioRadarDestination.RADIO -> RadioScreen(
                    viewModel = radioViewModel,
                    modifier = Modifier.weight(1f)
                )
                RadioRadarDestination.RADAR -> RadarScreen(
                    radarViewModel = radarViewModel,
                    radioViewModel = radioViewModel,
                    modifier = Modifier.weight(1f)
                )
            }
            NavigationCapsule(
                selected = destination,
                onSelected = { destination = it },
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }
    }
}
