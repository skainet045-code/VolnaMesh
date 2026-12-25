package com.volnamesh.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.volnamesh.app.presentation.theme.VolnaMeshTheme

class MainActivity : ComponentActivity() {
    private val refresh = mutableStateOf(0)
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh.value++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VolnaMeshTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PermissionOnboarding(
                        refreshKey = refresh.value,
                        onRequest = { permissions ->
                            if (permissions.isNotEmpty()) permissionLauncher.launch(permissions.toTypedArray())
                        }
                    )
                }
            }
        }
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun PermissionOnboarding(refreshKey: Int, onRequest: (List<String>) -> Unit) {
        val groups = remember(refreshKey) {
            listOf(
                "Bluetooth — поиск соседних устройств" to bluetoothPermissions(),
                "Wi-Fi Direct — высокоскоростной канал" to wifiPermissions(),
                "Местоположение — SOS-компас" to listOf(Manifest.permission.ACCESS_FINE_LOCATION),
                "Микрофон — Push-to-talk" to listOf(Manifest.permission.RECORD_AUDIO),
                "Уведомления — работа Mesh в фоне" to notificationPermissions()
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("ВолнаMesh", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Офлайн-связь между устройствами рядом. Интернет и центральный сервер не нужны.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                )
            }
            items(groups.size) { index ->
                val (title, permissions) = groups[index]
                val isGranted = permissions.all(::granted)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(if (isGranted) "Готово" else "Не выдано", color = if (isGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        if (!isGranted) {
                            Button(onClick = { onRequest(permissions.filterNot(::granted)) }) {
                                Text("Разрешить")
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Разрешения запрашиваются по отдельности и только перед использованием соответствующей функции.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    private fun bluetoothPermissions(): List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun wifiPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        Build.VERSION.SDK_INT >= 29 -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        else -> emptyList()
    }

    private fun notificationPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
}
