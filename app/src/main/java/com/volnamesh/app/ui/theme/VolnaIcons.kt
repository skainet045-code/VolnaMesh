package com.volnamesh.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object VolnaIcons {
    val WalkieTalkie: ImageVector by lazy {
        ImageVector.Builder("VolnaWalkieTalkie", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Transparent), stroke = SolidColor(VolnaColors.WalkieCyan), strokeLineWidth = 1.7f) {
                moveTo(8f, 3f); lineTo(8f, 6f); moveTo(8f, 4f); lineTo(13f, 2f)
                moveTo(6f, 6f); lineTo(17f, 6f); lineTo(18.5f, 8f); lineTo(18.5f, 21f)
                lineTo(5.5f, 21f); lineTo(5.5f, 8f); close()
                moveTo(8f, 10f); lineTo(16f, 10f); lineTo(16f, 14f); lineTo(8f, 14f); close()
                moveTo(9f, 17f); lineTo(15f, 17f)
                moveTo(20f, 8f); cubicTo(22f, 10f, 22f, 14f, 20f, 16f)
                moveTo(3.5f, 8f); cubicTo(1.5f, 10f, 1.5f, 14f, 3.5f, 16f)
            }
        }.build()
    }

    val Radar: ImageVector by lazy {
        ImageVector.Builder("VolnaRadar", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Transparent), stroke = SolidColor(VolnaColors.WalkieCyan), strokeLineWidth = 1.5f) {
                moveTo(12f, 2f); arcTo(10f, 10f, 0f, false, true, 12f, 22f)
                arcTo(10f, 10f, 0f, false, true, 12f, 2f)
                moveTo(12f, 6f); arcTo(6f, 6f, 0f, false, true, 12f, 18f)
                arcTo(6f, 6f, 0f, false, true, 12f, 6f)
                moveTo(12f, 10f); arcTo(2f, 2f, 0f, false, true, 12f, 14f)
                moveTo(12f, 12f); lineTo(20f, 5f)
                moveTo(12f, 12f); lineTo(12f, 2f)
            }
        }.build()
    }

    val Chats: ImageVector by lazy {
        ImageVector.Builder("VolnaChats", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Transparent), stroke = SolidColor(VolnaColors.MessengerEmerald), strokeLineWidth = 1.7f) {
                moveTo(3f, 5f); lineTo(17f, 5f); arcTo(3f, 3f, 0f, false, true, 20f, 8f)
                lineTo(20f, 14f); arcTo(3f, 3f, 0f, false, true, 17f, 17f)
                lineTo(10f, 17f); lineTo(5f, 21f); lineTo(5f, 17f)
                lineTo(6f, 17f); arcTo(3f, 3f, 0f, false, true, 3f, 14f); close()
                moveTo(8f, 9f); lineTo(15f, 9f); moveTo(8f, 13f); lineTo(14f, 13f)
                moveTo(8f, 2f); lineTo(19f, 2f); arcTo(3f, 3f, 0f, false, true, 22f, 5f)
            }
        }.build()
    }

    val ProfileShield: ImageVector by lazy {
        ImageVector.Builder("VolnaProfileShield", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Transparent), stroke = SolidColor(VolnaColors.MessengerEmerald), strokeLineWidth = 1.6f) {
                moveTo(12f, 2f); lineTo(20f, 5f); lineTo(20f, 11f)
                cubicTo(20f, 16f, 16.5f, 20f, 12f, 22f)
                cubicTo(7.5f, 20f, 4f, 16f, 4f, 11f); lineTo(4f, 5f); close()
                moveTo(9f, 10f); arcTo(3f, 3f, 0f, false, true, 15f, 10f)
                arcTo(3f, 3f, 0f, false, true, 9f, 10f)
                moveTo(7.5f, 16f); cubicTo(8.5f, 13.5f, 15.5f, 13.5f, 16.5f, 16f)
            }
        }.build()
    }
}
