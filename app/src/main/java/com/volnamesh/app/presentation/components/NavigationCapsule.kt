package com.volnamesh.app.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.theme.BorderSubtle
import com.volnamesh.app.presentation.theme.SignalOrange
import com.volnamesh.app.presentation.theme.SurfaceCard
import com.volnamesh.app.presentation.theme.TextPrimary
import com.volnamesh.app.presentation.theme.TextSecondary

enum class MainTab {
    RADIO,
    RADAR
}

@Composable
fun NavigationCapsule(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 30.dp, vertical = 12.dp),
        shape = RoundedCornerShape(28.dp),
        color = SurfaceCard,
        border = BorderStroke(1.dp, BorderSubtle),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                val background by animateColorAsState(
                    targetValue = if (selected) SignalOrange.copy(alpha = 0.18f) else SurfaceCard,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "tab-background"
                )
                val foreground by animateColorAsState(
                    targetValue = if (selected) SignalOrange else TextSecondary,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "tab-foreground"
                )
                Surface(
                    modifier = Modifier
                        .weight(1f),
                    onClick = { onSelectTab(tab) },
                    shape = RoundedCornerShape(22.dp),
                    color = background,
                    border = if (selected) BorderStroke(1.dp, SignalOrange.copy(alpha = 0.45f)) else null
                ) {
                    Text(
                        text = if (tab == MainTab.RADIO) "◉  РАЦИЯ" else "⌖  РАДАР / SOS",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = foreground,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
