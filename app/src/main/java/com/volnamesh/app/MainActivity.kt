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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.presentation.onboarding.OnboardingPermissionPolicy
import com.volnamesh.app.presentation.onboarding.OnboardingViewModel
import com.volnamesh.app.presentation.onboarding.PermissionFeature
import com.volnamesh.app.presentation.onboarding.PermissionOnboardingScreen
import com.volnamesh.app.presentation.theme.VolnaMeshTheme
import com.volnamesh.app.service.MeshForegroundService
import dagger.hilt.android.AndroidEntryPoint
import android.content.pm.PackageManager

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private lateinit var onboardingViewModel: OnboardingViewModel

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onboardingViewModel = ViewModelProvider(this)[OnboardingViewModel::class.java]
        refreshPermissionState()

        setContent {
            val state by onboardingViewModel.uiState.collectAsStateWithLifecycle()

            VolnaMeshTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PermissionOnboardingScreen(
                        state = state,
                        onRequestPermission = ::requestPermission,
                        onOpenBatterySettings = ::openBatterySettings,
                        onOpenAppSettings = ::openAppSettings,
                        onStartBackgroundService = ::startBackgroundService
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::onboardingViewModel.isInitialized) {
            refreshPermissionState()
        }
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

    private fun startBackgroundService() {
        try {
            ContextCompat.startForegroundService(
                this,
                MeshForegroundService.createStartIntent(this)
            )
        } catch (exception: RuntimeException) {
            Toast.makeText(
                this,
                "Android не разрешил запуск фоновой службы. Проверь разрешения и повтори из открытого приложения.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
