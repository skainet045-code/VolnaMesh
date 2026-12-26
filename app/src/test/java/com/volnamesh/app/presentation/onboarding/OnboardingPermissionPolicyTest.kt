package com.volnamesh.app.presentation.onboarding

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingPermissionPolicyTest {

    @Test
    fun bluetoothUsesLegacyLocationPermissionBeforeAndroid12() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.BLUETOOTH, 30)
        )
    }

    @Test
    fun bluetoothUsesNearbyDevicePermissionsFromAndroid12() {
        assertEquals(
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            ),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.BLUETOOTH, 31)
        )
    }

    @Test
    fun wifiDirectUsesLocationBeforeAndroid13() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.WIFI_DIRECT, 26)
        )
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.WIFI_DIRECT, 32)
        )
    }

    @Test
    fun wifiDirectUsesNearbyWifiFromAndroid13() {
        assertEquals(
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.WIFI_DIRECT, 33)
        )
    }

    @Test
    fun sosCompassAlwaysUsesFineLocation() {
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.SOS_COMPASS, 35)
        )
    }

    @Test
    fun microphonePermissionIsIndependentOfApiLevel() {
        assertEquals(
            listOf(Manifest.permission.RECORD_AUDIO),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.MICROPHONE, 26)
        )
        assertEquals(
            listOf(Manifest.permission.RECORD_AUDIO),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.MICROPHONE, 35)
        )
    }

    @Test
    fun notificationsAreRuntimePermissionOnlyFromAndroid13() {
        assertEquals(
            emptyList<String>(),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.NOTIFICATIONS, 32)
        )
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            OnboardingPermissionPolicy.permissionsFor(PermissionFeature.NOTIFICATIONS, 33)
        )
    }
}
