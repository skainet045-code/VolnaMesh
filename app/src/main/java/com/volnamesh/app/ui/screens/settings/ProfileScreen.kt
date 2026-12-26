package com.volnamesh.app.ui.screens.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.volnamesh.app.util.ApkSharer

@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenBatterySettings: () -> Unit,
    onProfileSaved: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("ПРОФИЛЬ И ЭФИР", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = state.callSign,
            onValueChange = viewModel::updateCallSign,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Позывной") },
            singleLine = true
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                viewModel.saveCallSign()
                onProfileSaved()
            }) { Text("Сохранить") }
            if (state.saved) Text("Сохранено")
        }
        Text("ID УЗЛА", style = MaterialTheme.typography.labelSmall)
        Text(state.nodeId, style = MaterialTheme.typography.titleMedium)
        Text("ПЕРЕДАТЬ ПРИЛОЖЕНИЕ БЕЗ ИНТЕРНЕТА", style = MaterialTheme.typography.titleMedium)
        Button(
            onClick = { shareInstalledApk(context) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Отправить APK по Bluetooth / Nearby") }
        Button(
            onClick = viewModel::startLocalApkShare,
            enabled = !state.sharing,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (state.sharing) "Запуск сервера…" else "Раздать по локальному Wi-Fi (QR)") }
        state.shareUrl?.let { url ->
            QrCode(url, Modifier.size(220.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp))
            Text(url, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = viewModel::stopLocalApkShare) { Text("Остановить сервер") }
        }
        Button(onClick = onOpenBatterySettings, modifier = Modifier.fillMaxWidth()) {
            Text("Защита от сна (Xiaomi / Samsung / Honor)")
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "Локальный сервер доступен только устройствам в одной Wi-Fi сети. Установка APK может потребовать разрешения Android на установку неизвестных приложений.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun shareInstalledApk(context: Context) {
    runCatching {
        val uri = ApkSharer.prepareInstallableApk(context)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Передать ВолнаMesh"))
    }.onFailure {
        android.widget.Toast.makeText(context, it.message ?: "Не удалось подготовить APK", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun QrCode(value: String, modifier: Modifier = Modifier) {
    val matrix = remember(value) {
        QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 256, 256)
    }
    Canvas(modifier = modifier) {
        val cellWidth = size.width / matrix.width
        val cellHeight = size.height / matrix.height
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                if (matrix[x, y]) {
                    drawRect(
                        color = Color.Black,
                        topLeft = androidx.compose.ui.geometry.Offset(x * cellWidth, y * cellHeight),
                        size = androidx.compose.ui.geometry.Size(cellWidth, cellHeight)
                    )
                }
            }
        }
    }
}
