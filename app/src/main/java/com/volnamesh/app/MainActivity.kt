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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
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
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var transportManager: HybridTransportManager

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
            val networkMode by transportManager.networkMode.collectAsStateWithLifecycle()
            val bridgeEnabled by transportManager.bridgeEnabledByUser.collectAsStateWithLifecycle()

            VolnaMeshTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PermissionOnboardingScreen(
                            state = state,
                            onRequestPermission = ::requestPermission,
                            onOpenBatterySettings = ::openBatterySettings,
                            onOpenAppSettings = ::openAppSettings,
                            onStartBackgroundService = ::startBackgroundService
                        )
                        Column(
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 18.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                if (networkMode == NetworkMode.ONLINE_HYBRID) "🟢 Онлайн + Mesh"
                                else "🟠 Автономный эфир",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Интернет-шлюз", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = bridgeEnabled,
                                    onCheckedChange = transportManager::setBridgeEnabled
                                )
                            }
                        }
                    }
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
