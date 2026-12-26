package com.volnamesh.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.core.power.BatteryOptimizationHelper
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import com.volnamesh.app.presentation.onboarding.OnboardingPermissionPolicy
import com.volnamesh.app.presentation.onboarding.OnboardingViewModel
import com.volnamesh.app.presentation.onboarding.PermissionFeature
import com.volnamesh.app.presentation.onboarding.PermissionOnboardingScreen
import com.volnamesh.app.service.MeshForegroundService
import com.volnamesh.app.ui.navigation.VolnaMainHost
import com.volnamesh.app.ui.screens.chat.ChatViewModel
import com.volnamesh.app.ui.screens.radar.RadarViewModel
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.screens.radio.PttViewModel
import com.volnamesh.app.ui.screens.settings.ProfileViewModel
import com.volnamesh.app.ui.theme.VolnaTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.content.pm.PackageManager

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private lateinit var onboardingViewModel: OnboardingViewModel
    private lateinit var pttViewModel: PttViewModel
    @Volatile private var meshUiActive = false

    @Inject lateinit var batteryOptimizationHelper: BatteryOptimizationHelper
    @Inject lateinit var transportManager: HybridTransportManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onboardingViewModel = ViewModelProvider(this)[OnboardingViewModel::class.java]
        pttViewModel = ViewModelProvider(this)[PttViewModel::class.java]
        val radioViewModel = ViewModelProvider(this)[RadioViewModel::class.java]
        val radarViewModel = ViewModelProvider(this)[RadarViewModel::class.java]
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        val profileViewModel = ViewModelProvider(this)[ProfileViewModel::class.java]
        refreshPermissionState()

        setContent {
            val onboarding by onboardingViewModel.uiState.collectAsStateWithLifecycle()
            val networkMode by transportManager.networkMode.collectAsStateWithLifecycle()
            val bridgeEnabled by transportManager.bridgeEnabledByUser.collectAsStateWithLifecycle()
            var showOnboarding by remember { mutableStateOf(true) }
            VolnaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (showOnboarding) {
                        Box(Modifier.fillMaxSize()) {
                            PermissionOnboardingScreen(
                                state = onboarding,
                                onRequestPermission = ::requestPermission,
                                onOpenBatterySettings = ::openBatterySettings,
                                onOpenAppSettings = ::openAppSettings,
                                onStartBackgroundService = { startBackgroundService(includeMicrophone = isGranted(android.Manifest.permission.RECORD_AUDIO)) }
                            )
                            Button(
                                onClick = {
                                    startBackgroundService(includeMicrophone = isGranted(android.Manifest.permission.RECORD_AUDIO))
                                    meshUiActive = true
                                    showOnboarding = false
                                },
                                modifier = Modifier.align(Alignment.BottomCenter).padding(18.dp)
                            ) { Text("Открыть ВолнаMesh") }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (networkMode == NetworkMode.ONLINE_HYBRID) "🟢 Онлайн + Mesh"
                                    else "🟠 Автономный эфир",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("Интернет-шлюз", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = bridgeEnabled,
                                    onCheckedChange = transportManager::setBridgeEnabled
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                VolnaMainHost(
                                radioViewModel = radioViewModel,
                                radarViewModel = radarViewModel,
                                chatViewModel = chatViewModel,
                                profileViewModel = profileViewModel,
                                onOpenBatterySettings = ::openBatterySettings,
                                pttViewModel = pttViewModel,
                                onOpenAutostartSettings = ::openAutostartSettings,
                                batteryOptimizationGuidance = batteryOptimizationHelper.userGuidance
                            )
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (meshUiActive && MeshForegroundService.isRunning && ::pttViewModel.isInitialized &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            pttViewModel.onHardwareKeyEvent(event.keyCode, event.action, event.repeatCount)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        if (::pttViewModel.isInitialized) pttViewModel.releaseActivePress()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::onboardingViewModel.isInitialized) refreshPermissionState()
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissionState() {
        val states = PermissionFeature.entries.associateWith { feature ->
            val required = OnboardingPermissionPolicy.permissionsFor(feature, Build.VERSION.SDK_INT)
            required.isEmpty() || required.all(::isGranted)
        }
        val power = getSystemService(PowerManager::class.java)
        onboardingViewModel.updatePermissionStates(
            permissionStates = states,
            isIgnoringBatteryOptimizations = power?.isIgnoringBatteryOptimizations(packageName) == true
        )
    }

    private fun requestPermission(feature: PermissionFeature) {
        val missing = OnboardingPermissionPolicy.permissionsFor(feature, Build.VERSION.SDK_INT)
            .filterNot(::isGranted)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    private fun openBatterySettings() {
        val result = batteryOptimizationHelper.requestIgnoreBatteryOptimizations(this)
        val message = when (result) {
            com.volnamesh.app.core.power.BatteryHelperResult.ALREADY_EXEMPT -> "Оптимизация батареи уже отключена для ВолнаMesh."
            com.volnamesh.app.core.power.BatteryHelperResult.OPENED_REQUEST_DIALOG -> "Подтвердите исключение из оптимизации батареи."
            com.volnamesh.app.core.power.BatteryHelperResult.OPENED_SYSTEM_SETTINGS,
            com.volnamesh.app.core.power.BatteryHelperResult.OPENED_FALLBACK -> "Найдите ВолнаMesh и выберите режим без ограничений, если он доступен."
            com.volnamesh.app.core.power.BatteryHelperResult.OPENED_OEM_AUTOSTART -> batteryOptimizationHelper.userGuidance
            com.volnamesh.app.core.power.BatteryHelperResult.UNAVAILABLE -> "Откройте настройки приложения вручную. " + batteryOptimizationHelper.userGuidance
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun openAutostartSettings() {
        val result = batteryOptimizationHelper.openAutostartSettings(this)
        val message = batteryOptimizationHelper.userGuidance +
            if (result == com.volnamesh.app.core.power.BatteryHelperResult.OPENED_OEM_AUTOSTART) {
                " Разрешите автозапуск ВолнаMesh."
            } else {
                " Системная страница автозапуска не найдена; следуйте инструкции выше вручную."
            }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: SecurityException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun startBackgroundService(includeMicrophone: Boolean = false) {
        try {
            ContextCompat.startForegroundService(
                this,
                MeshForegroundService.createStartIntent(this, includeMicrophone = includeMicrophone)
            )
        } catch (exception: RuntimeException) {
            Toast.makeText(
                this,
                "Android не разрешил запуск фоновой службы. Проверь разрешения Bluetooth и уведомлений.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
