package com.volnamesh.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.volnamesh.app.MainActivity
import com.volnamesh.app.R
import com.volnamesh.app.data.transport.HybridTransportManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

/**
 * Stage 1 foundation only: owns the visible service notification and lifecycle.
 * BLE/Wi-Fi transports are intentionally added in Stage 3; microphone capture in Stage 4.
 */
@AndroidEntryPoint
class MeshForegroundService : Service() {

    @Inject lateinit var transportManager: HybridTransportManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var transportsStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    transportManager.stop()
                    transportsStarted = false
                    ServiceCompat.stopForeground(this@MeshForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }

        val includeMicrophone = intent?.getBooleanExtra(EXTRA_MICROPHONE, false) == true
        if (includeMicrophone && !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val foregroundTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                if (includeMicrophone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            foregroundTypes
        )
        if (!transportsStarted) {
            transportsStarted = true
            serviceScope.launch {
                transportManager.start()
                launch {
                    transportManager.transportStatuses.collect { updateActiveNotification() }
                }
                launch {
                    transportManager.networkState.collect { updateActiveNotification() }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.launch {
            runCatching { transportManager.stop() }
            serviceScope.cancel()
        }
        super.onDestroy()
    }

    private fun updateActiveNotification() {
        val nearby = transportManager.transportStatuses.value.values
            .maxOfOrNull { it.connectedPeers } ?: 0
        val mode = when (transportManager.networkState.value) {
            com.volnamesh.app.data.transport.HybridNetworkState.ONLINE_HYBRID -> "Онлайн + Mesh"
            com.volnamesh.app.data.transport.HybridNetworkState.OFFLINE_MESH -> "Автономный эфир"
        }
        val notification = buildNotification("Эфир активен • Рядом: $nearby узлов • $mode")
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "ВолнаMesh — фоновая связь",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Постоянное уведомление о работе фоновой службы ВолнаMesh"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(
        statusText: String = "Эфир активен • Рядом: 0 узлов • Автономный эфир"
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopServiceIntent = PendingIntent.getService(
            this,
            REQUEST_STOP_SERVICE,
            Intent(this, MeshForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wave)
            .setContentTitle("ВолнаMesh")
            .setContentText(statusText)
            .setContentIntent(openAppIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Остановить", stopServiceIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "volnamesh_active_radio"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_OPEN_APP = 4102
        private const val REQUEST_STOP_SERVICE = 4103
        private const val ACTION_START = "com.volnamesh.app.action.START_MESH_SERVICE"
        private const val ACTION_STOP = "com.volnamesh.app.action.STOP_MESH_SERVICE"
        private const val EXTRA_MICROPHONE = "include_microphone"

        fun createStartIntent(context: Context, includeMicrophone: Boolean = false): Intent =
            Intent(context, MeshForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MICROPHONE, includeMicrophone)
    }
}
