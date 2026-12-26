package com.volnamesh.app.data.power

import com.volnamesh.app.data.settings.AppSettingsStore
import javax.inject.Inject
import javax.inject.Singleton

/** Persists the one-shot claim before the network send, preventing duplicate alerts after process death. */
@Singleton
class DeadManBatteryMonitor @Inject constructor(
    private val settings: AppSettingsStore
) {
    suspend fun onBatteryChanged(percent: Int, charging: Boolean): Boolean =
        settings.claimBatteryBeacon(percent.coerceIn(0, 100), charging)
}
