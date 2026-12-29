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
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.graphics.Color as AndroidColor
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.core.power.BatteryOptimizationHelper
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.core.license.LocalInstallationLicense
import com.volnamesh.app.presentation.onboarding.NicknameOnboardingScreen
import com.volnamesh.app.presentation.onboarding.OnboardingPermissionPolicy
import com.volnamesh.app.presentation.onboarding.OnboardingViewModel
import com.volnamesh.app.presentation.onboarding.PermissionFeature
import com.volnamesh.app.presentation.onboarding.PermissionOnboardingScreen
import com.volnamesh.app.service.MeshForegroundService
import com.volnamesh.app.ui.navigation.VolnaMainHost
import com.volnamesh.app.ui.screens.chat.ChatViewModel
import com.volnamesh.app.ui.screens.chat.NostrChatsViewModel
import com.volnamesh.app.ui.screens.radar.RadarViewModel
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.screens.settings.ProfileViewModel
import com.volnamesh.app.ui.theme.VolnaTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.content.pm.PackageManager

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private lateinit var onboardingViewModel: OnboardingViewModel
    @Volatile private var meshUiActive = false

    @Inject lateinit var batteryOptimizationHelper: BatteryOptimizationHelper
    @Inject lateinit var nostrIdentityStore: NostrIdentityStore

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissionState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0A0C10"))
        )
        super.onCreate(savedInstanceState)
        when (LocalInstallationLicense.verifyOrCreate(this)) {
            LocalInstallationLicense.Result.CREATED,
            LocalInstallationLicense.Result.VALID -> Unit
            LocalInstallationLicense.Result.INVALID -> {
                Toast.makeText(
                    this,
                    "Не удалось подтвердить целостность локальной лицензии установки. Переустановите приложение из официального источника.",
                    Toast.LENGTH_LONG
                ).show()
                finish()
                return
            }
        }
        onboardingViewModel = ViewModelProvider(this)[OnboardingViewModel::class.java]
        val radioViewModel = ViewModelProvider(this)[RadioViewModel::class.java]
        val radarViewModel = ViewModelProvider(this)[RadarViewModel::class.java]
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        val nostrChatsViewModel = ViewModelProvider(this)[NostrChatsViewModel::class.java]
        val profileViewModel = ViewModelProvider(this)[ProfileViewModel::class.java]
        refreshPermissionState()
        val localProfileStore = LocalProfileStore(this)

        setContent {
            val onboarding by onboardingViewModel.uiState.collectAsStateWithLifecycle()
            var showNicknameSetup by remember { mutableStateOf(localProfileStore.nickname() == null) }
            var showOnboarding by remember { mutableStateOf(true) }
            LaunchedEffect(Unit) {
                val permissionsAlreadyGranted = PermissionFeature.entries.all { feature ->
                    OnboardingPermissionPolicy.permissionsFor(feature, Build.VERSION.SDK_INT).all(::isGranted)
                }
                if (permissionsAlreadyGranted) {
                    startBackgroundService(includeMicrophone = isGranted(android.Manifest.permission.RECORD_AUDIO))
                    meshUiActive = true
                    showOnboarding = false
                }
            }
            VolnaTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = MaterialTheme.colorScheme.background
                ) { contentPadding ->
                    Surface(
                        modifier = Modifier.fillMaxSize().padding(contentPadding)
                            .statusBarsPadding().navigationBarsPadding(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                    if (showNicknameSetup) {
                        NicknameOnboardingScreen(
                            initialNickname = localProfileStore.callSign().orEmpty(),
                            onCreateIdentity = { nickname ->
                                runCatching {
                                    // Create/load the local cryptographic identity before marking onboarding complete.
                                    nostrIdentityStore.publicKeyNpub()
                                    localProfileStore.saveNickname(nickname)
                                    showNicknameSetup = false
                                }.onFailure { error ->
                                    Toast.makeText(
                                        this@MainActivity,
                                        error.message ?: "Не удалось создать локальный профиль",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        )
                    } else if (showOnboarding) {
                        Box(Modifier.fillMaxSize()) {
                            PermissionOnboardingScreen(
                                state = onboarding,
                                onRequestPermission = ::requestPermission,
                                onOpenBatterySettings = ::openBatterySettings,
                                onOpenAppSettings = ::openAppSettings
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
                        Box(Modifier.fillMaxSize()) {
                            VolnaMainHost(
                                radioViewModel = radioViewModel,
                                radarViewModel = radarViewModel,
                                chatViewModel = chatViewModel,
                                nostrChatsViewModel = nostrChatsViewModel,
                                profileViewModel = profileViewModel,
                                onOpenBatterySettings = ::openBatterySettings,
                                onOpenAutostartSettings = ::openAutostartSettings,
                                batteryOptimizationGuidance = batteryOptimizationHelper.userGuidance,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    }
                }
            }
        }
    }


    override fun onPause() {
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
