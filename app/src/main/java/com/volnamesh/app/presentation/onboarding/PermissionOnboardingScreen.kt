package com.volnamesh.app.presentation.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private data class PermissionCardContent(
    val feature: PermissionFeature,
    val title: String,
    val description: String
)

private val permissionCards = listOf(
    PermissionCardContent(
        PermissionFeature.BLUETOOTH,
        "Bluetooth LE",
        "Поиск соседних устройств, короткие Mesh-пакеты и маяки."
    ),
    PermissionCardContent(
        PermissionFeature.WIFI_DIRECT,
        "Wi-Fi Direct",
        "Локальный высокоскоростной канал между телефонами."
    ),
    PermissionCardContent(
        PermissionFeature.SOS_COMPASS,
        "SOS-компас",
        "GPS не запрашивается при старте. Доступ появится при первом использовании SOS-компаса."
    ),
    PermissionCardContent(
        PermissionFeature.MICROPHONE,
        "Микрофон / PTT",
        "Микрофон не запрашивается при старте. Доступ появится при первом удержании PTT."
    ),
    PermissionCardContent(
        PermissionFeature.NOTIFICATIONS,
        "Уведомления",
        "Показывают состояние фоновой службы и позволяют её остановить."
    )
)

@Composable
fun PermissionOnboardingScreen(
    state: OnboardingUiState,
    onRequestPermission: (PermissionFeature) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onStartBackgroundService: () -> Unit
) {
    var showAutostartHelp by remember { mutableStateOf(false) }

    if (showAutostartHelp) {
        AlertDialog(
            onDismissRequest = { showAutostartHelp = false },
            title = { Text("Автозапуск и фоновая работа") },
            text = {
                Text(
                    "Названия пунктов отличаются по версии прошивки. " +
                        "Проверь настройки приложения и разреши фоновую работу:\n\n" +
                        "• Samsung: Батарея → Ограничения фонового использования → Никогда не спящие приложения.\n" +
                        "• Xiaomi / Redmi / POCO: Автозапуск и Батарея → Без ограничений.\n" +
                        "• HONOR / Huawei: Запуск приложений → вручную разрешить автозапуск, " +
                        "вторичный запуск и работу в фоне.\n\n" +
                        "Система может всё равно ограничивать фоновые задачи. " +
                        "ВолнаMesh не меняет эти настройки без твоего действия."
                )
            },
            confirmButton = {
                TextButton(onClick = { showAutostartHelp = false }) {
                    Text("Понятно")
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "ВОЛНА / MESH",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Связь рядом.\nБез сети.",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        "Офлайн-рация и Mesh-чат между телефонами. " +
                            "Нет центрального сервера; соединение строится напрямую между устройствами.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "СТАТУС СИСТЕМЫ",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "P2P • LOCAL",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Text(
                        "Разрешай доступ отдельно — только перед использованием нужной функции.",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            items(permissionCards.size) { index ->
                val card = permissionCards[index]
                val permissionsRequired = OnboardingPermissionPolicy.permissionsFor(
                    card.feature,
                    android.os.Build.VERSION.SDK_INT
                )
                val isGranted = state.permissionStates[card.feature]
                    ?: permissionsRequired.isEmpty()
                PermissionCard(
                    content = card,
                    isGranted = isGranted,
                    permissionNotRequired = permissionsRequired.isEmpty(),
                    requestOnDemand = card.feature == PermissionFeature.MICROPHONE ||
                        card.feature == PermissionFeature.SOS_COMPASS,
                    onRequest = { onRequestPermission(card.feature) }
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "ФОНОВАЯ РАБОТА",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (state.isIgnoringBatteryOptimizations) {
                                "Система сообщает, что для приложения отключена оптимизация батареи."
                            } else {
                                "Оптимизация батареи может ограничивать длительную фоновую работу. " +
                                    "Это настройка Android, и её нужно проверить вручную."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenBatterySettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                        ) {
                            Text("Настройки батареи")
                        }
                        OutlinedButton(
                            onClick = onOpenAppSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                        ) {
                            Text("Настройки приложения")
                        }
                        TextButton(
                            onClick = { showAutostartHelp = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Инструкция для Samsung / Xiaomi / HONOR")
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = onStartBackgroundService,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        "Включить фоновую службу",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    "Запустит Mesh-эфир BLE/Wi-Fi. Доступ к микрофону и GPS запрашивается отдельно — только при использовании PTT и SOS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
                )
            }
        }
    }
}

@Composable
private fun PermissionCard(
    content: PermissionCardContent,
    isGranted: Boolean,
    permissionNotRequired: Boolean,
    requestOnDemand: Boolean,
    onRequest: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    content.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    when {
                        permissionNotRequired -> "НЕ НУЖНО"
                        isGranted -> "ГОТОВО"
                        requestOnDemand -> "ПО ТРЕБОВАНИЮ"
                        else -> "НУЖНО"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        permissionNotRequired -> MaterialTheme.colorScheme.secondary
                        isGranted -> MaterialTheme.colorScheme.primary
                        requestOnDemand -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.error
                    },
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                content.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!permissionNotRequired && !isGranted && !requestOnDemand) {
                Button(
                    onClick = onRequest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                ) {
                    Text("Разрешить")
                }
            } else if (requestOnDemand && !isGranted) {
                Text(
                    "Разрешение появится при первом действии с этой функцией.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}
