package com.volnamesh.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.ui.components.FloatingGlassNavBar
import com.volnamesh.app.ui.components.GlassNavDestination
import com.volnamesh.app.ui.components.LiveStatusHeader
import com.volnamesh.app.ui.screens.chat.ChatViewModel
import com.volnamesh.app.ui.screens.chat.NostrChatsScreen
import com.volnamesh.app.ui.screens.chat.NostrChatsViewModel
import com.volnamesh.app.ui.screens.radar.RadarScreen
import com.volnamesh.app.ui.screens.radar.RadarViewModel
import com.volnamesh.app.ui.screens.radio.RadioScreen
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.screens.settings.ProfileScreen
import com.volnamesh.app.ui.screens.settings.ProfileViewModel
import com.volnamesh.app.ui.theme.VolnaColors
import com.volnamesh.app.ui.theme.VolnaTheme

@Composable
fun VolnaMainHost(
    radioViewModel: RadioViewModel,
    radarViewModel: RadarViewModel,
    chatViewModel: ChatViewModel,
    nostrChatsViewModel: NostrChatsViewModel,
    profileViewModel: ProfileViewModel,
    onOpenBatterySettings: () -> Unit,
    onOpenAutostartSettings: () -> Unit,
    batteryOptimizationGuidance: String,
    modifier: Modifier = Modifier
) {
    val radio by radioViewModel.uiState.collectAsStateWithLifecycle()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var destination by rememberSaveable { mutableStateOf(GlassNavDestination.RADIO) }
    BackHandler(enabled = destination != GlassNavDestination.RADIO) {
        destination = GlassNavDestination.RADIO
    }

    VolnaTheme {
        Column(
            modifier = modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(VolnaColors.BackgroundDeep, VolnaColors.SurfaceDeep, VolnaColors.BackgroundDeep)))
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LiveStatusHeader(
                networkMode = radio.networkMode,
                nearbyPeerCount = radio.nearbyPeerCount,
                longRangeEnabled = radio.longRangeEnabled,
                codedPhySupported = radio.codedPhySupported && radio.extendedAdvertisingSupported,
                actualPhy = radio.actualPhy,
                longRangeControlEnabled = radio.effectivePowerProfile == PowerProfile.BALANCED,
                onLongRangeChange = radioViewModel::setLongRangeEnabled,
                onOpenProfile = { destination = GlassNavDestination.PROFILE }
            )
            Crossfade(
                targetState = destination,
                modifier = Modifier.weight(1f).clipToBounds(),
                animationSpec = tween(durationMillis = 220),
                label = "main-navigation"
            ) { target ->
                when (target) {
                    GlassNavDestination.RADIO -> RadioScreen(radioViewModel, Modifier.fillMaxSize())
                    GlassNavDestination.RADAR -> RadarScreen(radarViewModel, radioViewModel, Modifier.fillMaxSize())
                    GlassNavDestination.CHATS -> NostrChatsScreen(nostrChatsViewModel, Modifier.fillMaxSize())
                    GlassNavDestination.PROFILE -> ProfileScreen(
                        viewModel = profileViewModel,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onProfileSaved = radioViewModel::refreshProfile,
                        selectedPowerProfile = radio.selectedPowerProfile,
                        effectivePowerProfile = radio.effectivePowerProfile,
                        powerProfileAutomatic = radio.powerProfileAutomatic,
                        onPowerProfileChange = radioViewModel::setPowerProfile,
                        audioRouteLabel = radio.audioRouteLabel,
                        onToggleAudioRoute = radioViewModel::toggleAudioRoute,
                        onOpenAutostartSettings = onOpenAutostartSettings,
                        batteryOptimizationGuidance = batteryOptimizationGuidance,
                        longRangeEnabled = radio.longRangeEnabled,
                        codedPhySupported = radio.codedPhySupported && radio.extendedAdvertisingSupported,
                        actualPhy = radio.actualPhy,
                        longRangeControlEnabled = radio.effectivePowerProfile == PowerProfile.BALANCED,
                        onLongRangeChange = radioViewModel::setLongRangeEnabled,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            if (!imeVisible) {
                FloatingGlassNavBar(
                    selected = destination,
                    onSelected = { destination = it },
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}
