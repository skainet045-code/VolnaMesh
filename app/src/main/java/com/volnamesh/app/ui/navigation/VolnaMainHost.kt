package com.volnamesh.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import com.volnamesh.app.ui.theme.VolnaColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.ui.components.LiveStatusHeader
import com.volnamesh.app.ui.screens.chat.ChatScreen
import com.volnamesh.app.ui.screens.chat.ChatViewModel
import com.volnamesh.app.ui.screens.radar.RadarScreen
import com.volnamesh.app.ui.screens.radar.RadarViewModel
import com.volnamesh.app.ui.screens.radio.RadioScreen
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.screens.radio.PttViewModel
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.ui.screens.settings.ProfileScreen
import com.volnamesh.app.ui.screens.settings.ProfileViewModel
import com.volnamesh.app.ui.theme.VolnaTheme

private enum class MainDestination { RADIO, RADAR, CHATS, PROFILE }

@Composable
fun VolnaMainHost(
    radioViewModel: RadioViewModel,
    radarViewModel: RadarViewModel,
    chatViewModel: ChatViewModel,
    profileViewModel: ProfileViewModel,
    onOpenBatterySettings: () -> Unit,
    pttViewModel: PttViewModel,
    onOpenAutostartSettings: () -> Unit,
    batteryOptimizationGuidance: String,
    modifier: Modifier = Modifier
) {
    val radio by radioViewModel.uiState.collectAsStateWithLifecycle()
    val volumePttEnabled by pttViewModel.volumePttEnabled.collectAsStateWithLifecycle()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var destination by remember { mutableStateOf(MainDestination.RADIO) }
    VolnaTheme {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(VolnaColors.ObsidianBg, VolnaColors.SurfaceDeep, VolnaColors.ObsidianBg)
                    )
                )
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiveStatusHeader(
                networkMode = radio.networkMode,
                nearbyPeerCount = radio.nearbyPeerCount,
                longRangeEnabled = radio.longRangeEnabled,
                codedPhySupported = radio.codedPhySupported && radio.extendedAdvertisingSupported,
                actualPhy = radio.actualPhy,
                longRangeControlEnabled = radio.effectivePowerProfile == PowerProfile.BALANCED,
                onLongRangeChange = radioViewModel::setLongRangeEnabled,
                bridgeEnabled = radio.bridgeEnabled,
                onBridgeChange = radioViewModel::setBridgeEnabled,
                onOpenProfile = { destination = MainDestination.PROFILE }
            )
            when (destination) {
                MainDestination.RADIO -> Box(Modifier.weight(1f).clipToBounds()) { RadioScreen(radioViewModel, Modifier.fillMaxSize()) }
                MainDestination.RADAR -> Box(Modifier.weight(1f).clipToBounds()) { RadarScreen(radarViewModel, radioViewModel, Modifier.fillMaxSize()) }
                MainDestination.CHATS -> Box(Modifier.weight(1f).clipToBounds()) { ChatScreen(chatViewModel, Modifier.fillMaxSize()) }
                MainDestination.PROFILE -> Box(Modifier.weight(1f).clipToBounds()) {
                    ProfileScreen(
                        viewModel = profileViewModel,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onProfileSaved = radioViewModel::refreshProfile,
                        selectedPowerProfile = radio.selectedPowerProfile,
                        effectivePowerProfile = radio.effectivePowerProfile,
                        powerProfileAutomatic = radio.powerProfileAutomatic,
                        onPowerProfileChange = radioViewModel::setPowerProfile,
                        volumePttEnabled = volumePttEnabled,
                        onVolumePttEnabledChange = pttViewModel::setVolumePttEnabled,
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
            if (!imeVisible) Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = VolnaColors.SurfaceCard,
                border = BorderStroke(1.dp, VolnaColors.BorderSubtle),
                shadowElevation = 10.dp
            ) {
                NavigationBar(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = VolnaColors.TextSecondary,
                    tonalElevation = 0.dp
                ) {
                NavigationBarItem(
                    selected = destination == MainDestination.RADIO,
                    onClick = { destination = MainDestination.RADIO },
                    icon = { Icon(Icons.Outlined.Mic, contentDescription = "Рация") },
                    label = { Text("Рация") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        selectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        unselectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        unselectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        indicatorColor = com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.14f)
                    )
                )
                NavigationBarItem(
                    selected = destination == MainDestination.RADAR,
                    onClick = { destination = MainDestination.RADAR },
                    icon = { Icon(Icons.Outlined.Explore, contentDescription = "Радар и SOS") },
                    label = { Text("Радар") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        selectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        unselectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        unselectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        indicatorColor = com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.14f)
                    )
                )
                NavigationBarItem(
                    selected = destination == MainDestination.CHATS,
                    onClick = { destination = MainDestination.CHATS },
                    icon = { Icon(Icons.Outlined.Chat, contentDescription = "Чаты") },
                    label = { Text("Чаты") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        selectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        unselectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        unselectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        indicatorColor = com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.14f)
                    )
                )
                NavigationBarItem(
                    selected = destination == MainDestination.PROFILE,
                    onClick = { destination = MainDestination.PROFILE },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = "Профиль") },
                    label = { Text("Профиль") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        selectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                        unselectedIconColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        unselectedTextColor = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                        indicatorColor = com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.14f)
                    )
                )
                }
            }
        }
    }
}
(
    label: String,
    profile: PowerProfile,
    selected: PowerProfile,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected == profile) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface,
            contentColor = if (selected == profile) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
        )
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
