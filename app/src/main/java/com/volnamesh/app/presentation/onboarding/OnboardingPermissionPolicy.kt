package com.volnamesh.app.presentation.onboarding

import android.Manifest
import android.annotation.SuppressLint

/**
 * Runtime permissions are grouped by the feature that actually needs them.
 * Empty lists mean that the Android version does not require a runtime permission.
 */
enum class PermissionFeature {
    BLUETOOTH,
    WIFI_DIRECT,
    SOS_COMPASS,
    MICROPHONE,
    NOTIFICATIONS
}

object OnboardingPermissionPolicy {

    @SuppressLint("InlinedApi")
    fun permissionsFor(feature: PermissionFeature, sdkInt: Int): List<String> =
        when (feature) {
            PermissionFeature.BLUETOOTH -> if (sdkInt >= 31) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

            PermissionFeature.WIFI_DIRECT -> if (sdkInt >= 33) {
                listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                // Wi-Fi Direct peer discovery requires location permission on Android 8–12.
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

            PermissionFeature.SOS_COMPASS ->
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)

            PermissionFeature.MICROPHONE ->
                listOf(Manifest.permission.RECORD_AUDIO)

            PermissionFeature.NOTIFICATIONS -> if (sdkInt >= 33) {
                listOf(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                emptyList()
            }
        }
}
