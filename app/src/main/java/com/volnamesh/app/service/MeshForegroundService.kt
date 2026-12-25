package com.volnamesh.app.service

import android.Manifest
import android.annotation.SuppressLint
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
import com.volnamesh.app.core.power.MeshSystemMonitor
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Owns the visible Mesh lifetime. Microphone FGS type is added only when the
 * visible PTT UI explicitly requests it with RECORD_AUDIO already granted.
 */
@AndroidEntryPoint
class MeshForegroundService : Service() {
    @Inject lateinit var transportManager: HybridTransportManager
    @Inject lateinit var systemMonitor: MeshSystemMonitor
    @Inject lateinit var bleTransport: BleMeshTransport
    @Inject lateinit var pttAudioPlayer: PttAudioPlayer
    @Inject lateinit var pttAudioRecorder: PttAudioRecorder

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var managerStartJob: Job? = null
    private var notificationJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            serviceScope.launch {
                notificationJob?.cancel()
                pttAudioRecorder.stop(downgradeForegroundService = false)
                pttAudioPlayer.stop()
                transportManager.stop()
                systemMonitor.stop()
                ServiceCompat.stopForeground(this@MeshForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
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
            buildNotification(0, NetworkMode.OFFLINE_MESH),
            foregroundTypes
        )

        systemMonitor.start()
        if (managerStartJob?.isActive != true) {
            managerStartJob = serviceScope.launch {
                runCatching { transportManager.start() }
                runCatching { pttAudioPlayer.start() }
                observeNotificationState()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        notificationJob?.cancel()
        serviceScope.cancel()
        systemMonitor.stop()
        super.onDestroy()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun observeNotificationState() {
        if (notificationJob?.isActive == true) return
        notificationJob = serviceScope.launch {
            combine(
                bleTransport.peerCount,
                transportManager.networkMode
            ) { peerCount, mode -> peerCount to mode }
                .collect { (peerCount, mode) ->
                    val notification = buildNotification(peerCount, mode)
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification)
                }
        }
    }

    private fun buildNotification(
        peerCount: Int,
        networkMode: NetworkMode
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
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val modeLabel = if (networkMode == NetworkMode.ONLINE_HYBRID) {
            "Онлайн + Mesh"
        } else {
            "Автономный эфир: BLE/Wi-Fi"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wave)
            .setContentTitle("ВолнаMesh")
            .setContentText("Эфир активен • Рядом: $peerCount узлов • $modeLabel")
            .setContentIntent(openAppIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Остановить", stopServiceIntent)
            .build()
    }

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

        fun createStopIntent(context: Context): Intent =
            Intent(context, MeshForegroundService::class.java).setAction(ACTION_STOP)
    }
}
