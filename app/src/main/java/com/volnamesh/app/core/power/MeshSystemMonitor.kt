package com.volnamesh.app.core.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Supplies validated default-Internet state and battery policy inputs to the
 * transport manager. Wi-Fi Direct P2P reachability is deliberately not treated
 * as Internet connectivity.
 */
class MeshSystemMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val mutableInternetValidated = MutableStateFlow(false)
    val internetValidated: StateFlow<Boolean> = mutableInternetValidated.asStateFlow()

    private val mutableBatteryStatus = MutableStateFlow(BatteryStatus(100, false))
    val batteryStatus: StateFlow<BatteryStatus> = mutableBatteryStatus.asStateFlow()

    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val mutableScreenInteractive = MutableStateFlow(powerManager.isInteractive)
    val screenInteractive: StateFlow<Boolean> = mutableScreenInteractive.asStateFlow()

    @Volatile private var started = false
    @Volatile private var systemBatteryLow = false
    private var receiverRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNetworkCapabilities(network)
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            mutableInternetValidated.value = isValidatedInternet(networkCapabilities)
        }

        override fun onLost(network: Network) {
            val active = connectivityManager.activeNetwork
            mutableInternetValidated.value = active?.let { current ->
                connectivityManager.getNetworkCapabilities(current)?.let(::isValidatedInternet)
            } ?: false
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_LOW -> systemBatteryLow = true
                Intent.ACTION_BATTERY_OKAY -> systemBatteryLow = false
                Intent.ACTION_SCREEN_ON -> {
                    mutableScreenInteractive.value = true
                    return
                }
                Intent.ACTION_SCREEN_OFF -> {
                    mutableScreenInteractive.value = false
                    return
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    if (level >= 0 && scale > 0) {
                        val percent = (level * 100 / scale).coerceIn(0, 100)
                        mutableBatteryStatus.value = BatteryStatus(percent, systemBatteryLow)
                        return
                    }
                }
            }
            val current = mutableBatteryStatus.value
            mutableBatteryStatus.value = current.copy(systemLow = systemBatteryLow)
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true

        runCatching {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            val active = connectivityManager.activeNetwork
            mutableInternetValidated.value = active?.let { network ->
                connectivityManager.getNetworkCapabilities(network)?.let(::isValidatedInternet)
            } ?: false
        }.onFailure {
            mutableInternetValidated.value = false
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        val sticky = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                batteryReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            ).also { receiverRegistered = true }
        }.getOrNull()
        sticky?.let { batteryReceiver.onReceive(appContext, it) }
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(batteryReceiver) }
            receiverRegistered = false
        }
        mutableInternetValidated.value = false
    }

    private fun updateNetworkCapabilities(network: Network) {
        val capabilities = connectivityManager.getNetworkCapabilities(network)
        mutableInternetValidated.value = capabilities?.let(::isValidatedInternet) ?: false
    }

    private fun isValidatedInternet(capabilities: NetworkCapabilities): Boolean =
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
