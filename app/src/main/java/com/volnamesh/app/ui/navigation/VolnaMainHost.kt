package com.volnamesh.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
    modifier: Modifier = Modifier
) {
    val radio by radioViewModel.uiState.collectAsStateWithLifecycle()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var destination by remember { mutableStateOf(MainDestination.RADIO) }
    VolnaTheme {
        Column(
            modifier = modifier.fillMaxSize().imePadding().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiveStatusHeader(
                networkMode = radio.networkMode,
                nearbyPeerCount = radio.nearbyPeerCount,
                longRangeEnabled = radio.longRangeEnabled,
                codedPhySupported = radio.codedPhySupported && radio.extendedAdvertisingSupported,
                actualPhy = radio.actualPhy,
                onLongRangeChange = radioViewModel::setLongRangeEnabled
            )
            when (destination) {
                MainDestination.RADIO -> Box(Modifier.weight(1f).clipToBounds()) { RadioScreen(radioViewModel, Modifier.fillMaxSize()) }
                MainDestination.RADAR -> Box(Modifier.weight(1f).clipToBounds()) { RadarScreen(radarViewModel, radioViewModel, Modifier.fillMaxSize()) }
                MainDestination.CHATS -> Box(Modifier.weight(1f).clipToBounds()) { ChatScreen(chatViewModel, Modifier.fillMaxSize()) }
                MainDestination.PROFILE -> Box(Modifier.weight(1f).clipToBounds()) {
                    ProfileScreen(
                        profileViewModel,
                        onOpenBatterySettings,
                        radioViewModel::refreshProfile,
                        Modifier.fillMaxSize()
                    )
                }
            }
            if (!imeVisible) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = destination == MainDestination.RADIO,
                    onClick = { destination = MainDestination.RADIO },
                    icon = { Icon(Icons.Outlined.Mic, contentDescription = "Рация") },
                    label = { Text("Рация") },
                    colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                )
                NavigationBarItem(
                    selected = destination == MainDestination.RADAR,
                    onClick = { destination = MainDestination.RADAR },
                    icon = { Icon(Icons.Outlined.Explore, contentDescription = "Радар и SOS") },
                    label = { Text("Радар") }
                )
                NavigationBarItem(
                    selected = destination == MainDestination.CHATS,
                    onClick = { destination = MainDestination.CHATS },
                    icon = { Icon(Icons.Outlined.Chat, contentDescription = "Чаты") },
                    label = { Text("Чаты") }
                )
                NavigationBarItem(
                    selected = destination == MainDestination.PROFILE,
                    onClick = { destination = MainDestination.PROFILE },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = "Профиль") },
                    label = { Text("Профиль") }
                )
            }
        }
    }
}
