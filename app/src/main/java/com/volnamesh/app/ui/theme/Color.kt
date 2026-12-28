package com.volnamesh.app.ui.theme

import androidx.compose.ui.graphics.Color

object VolnaColors {
    val BackgroundDeep = Color(0xFF06080D)
    val SurfaceGlass = Color(0xFF101520).copy(alpha = 0.80f)
    val SurfaceCard = Color(0xFF131926)
    val SurfaceElevated = Color(0xFF1A2234)
    val BorderTop = Color.White.copy(alpha = 0.16f)
    val BorderBottom = Color.White.copy(alpha = 0.03f)

    val WalkieCyan = Color(0xFF00E5FF)
    val WalkieAmber = Color(0xFFFFAB00)
    val MessengerEmerald = Color(0xFF00E676)
    val MessengerBubbleStart = Color(0xFF0F2942)
    val MessengerBubbleEnd = Color(0xFF133B5C)

    val TextPrimary = Color(0xFFF4F7FC)
    val TextSecondary = Color(0xFF9BA9BC)
    val TextMuted = Color(0xFF68778B)
    val AlertCrimson = Color(0xFFFF5268)
    val Outline = Color.White.copy(alpha = 0.10f)

    // Compatibility aliases retained for existing screens during the staged migration.
    val ObsidianBg = BackgroundDeep
    val SurfaceDeep = Color(0xFF0A0E16)
    val SurfaceRaised = SurfaceElevated
    val CyberCyan = WalkieCyan
    val RadarEmerald = MessengerEmerald
    val Brass = WalkieCyan
    val BrassMuted = Color(0xFF087E8B)
    val SignalOrange = WalkieAmber
    val Steel = TextMuted
    val BorderSubtle = Outline
}
