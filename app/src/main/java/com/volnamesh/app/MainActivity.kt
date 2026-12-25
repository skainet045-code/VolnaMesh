package com.volnamesh.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.presentation.navigation.StageAAppShell
import com.volnamesh.app.presentation.onboarding.OnboardingPermissionPolicy
import com.volnamesh.app.presentation.onboarding.OnboardingViewModel
import com.volnamesh.app.presentation.onboarding.PermissionFeature
import com.volnamesh.app.presentation.onboarding.PermissionOnboardingScreen
import com.volnamesh.app.presentation.ptt.PttViewModel
import com.volnamesh.app.presentation.radar.RadarViewModel
import com.volnamesh.app.presentation.theme.VolnaTheme
import com.volnamesh.app.service.MeshForegroundService
import dagger.hilt.android.AndroidEntryPoint
import android.content.pm.PackageManager

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var onboardingViewModel: OnboardingViewModel
    private lateinit var pttViewModel: PttViewModel
    private lateinit var radarViewModel: RadarViewModel

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onboardingViewModel = ViewModelProvider(this)[OnboardingViewModel::class.java]
        pttViewModel = ViewModelProvider(this)[PttViewModel::class.java]
        radarViewModel = ViewModelProvider(this)[RadarViewModel::class.java]
        refreshPermissionState()

        setContent {
            val state by onboardingViewModel.uiState.collectAsStateWithLifecycle()
            var appReady by rememberSaveable { mutableStateOf(false) }

            VolnaTheme {
                if (appReady) {
                    StageAAppShell(
                        pttViewModel = pttViewModel,
                        radarViewModel = radarViewModel,
                        hasMicrophonePermission =
                            state.permissionStates[PermissionFeature.MICROPHONE] == true,
                        hasLocationPermission =
                            state.permissionStates[PermissionFeature.SOS_COMPASS] == true,
                        onRequestMicrophonePermission = {
                            requestPermission(PermissionFeature.MICROPHONE)
                        },
                        onRequestLocationPermission = {
                            requestPermission(PermissionFeature.SOS_COMPASS)
                        }
                    )
                } else {
                    PermissionOnboardingScreen(
                        state = state,
                        onRequestPermission = ::requestPermission,
                        onOpenBatterySettings = ::openBatterySettings,
                        onOpenAppSettings = ::openAppSettings,
                        onStartBackgroundService = {
                            if (startBackgroundService()) appReady = true
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::onboardingViewModel.isInitialized) refreshPermissionState()
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissionState() {
        val permissionStates = PermissionFeature.entries.associateWith { feature ->
            val requiredPermissions = OnboardingPermissionPolicy.permissionsFor(
                feature,
                Build.VERSION.SDK_INT
            )
            requiredPermissions.isEmpty() || requiredPermissions.all(::isGranted)
        }
        val powerManager = getSystemService(PowerManager::class.java)
        val isIgnoringBatteryOptimizations =
            powerManager?.isIgnoringBatteryOptimizations(packageName) == true

        onboardingViewModel.updatePermissionStates(
            permissionStates = permissionStates,
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
        )
    }

    private fun requestPermission(feature: PermissionFeature) {
        val missingPermissions = OnboardingPermissionPolicy.permissionsFor(
            feature,
            Build.VERSION.SDK_INT
        ).filterNot(::isGranted)

        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAppSettings()
        } catch (_: SecurityException) {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        try {
            startActivity(detailsIntent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: SecurityException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun startBackgroundService(): Boolean {
        val transportPermissions = (
            OnboardingPermissionPolicy.permissionsFor(
                PermissionFeature.BLUETOOTH,
                Build.VERSION.SDK_INT
            ) + OnboardingPermissionPolicy.permissionsFor(
                PermissionFeature.WIFI_DIRECT,
                Build.VERSION.SDK_INT
            )
        ).distinct().filterNot(::isGranted)

        if (transportPermissions.isNotEmpty()) {
            permissionLauncher.launch(transportPermissions.toTypedArray())
            Toast.makeText(
                this,
                "Разреши Bluetooth и Wi-Fi Direct, затем снова включи эфир.",
                Toast.LENGTH_LONG
            ).show()
            return false
        }

        return try {
            ContextCompat.startForegroundService(
                this,
                MeshForegroundService.createStartIntent(this)
            )
            true
        } catch (exception: RuntimeException) {
            Toast.makeText(
                this,
                "Android не разрешил запуск фоновой службы. Проверь разрешения и повтори.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }
}
