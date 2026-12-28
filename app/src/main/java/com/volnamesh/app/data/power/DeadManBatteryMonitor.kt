package com.volnamesh.app.data.power

import com.volnamesh.app.data.settings.AppSettingsStore
import javax.inject.Inject
import javax.inject.Singleton

/** Coordinates an atomic, process-death-safe one-shot claim for the 5% battery beacon. */
@Singleton
class DeadManBatteryMonitor @Inject constructor(
    private val settings: AppSettingsStore
) {
    suspend fun onBatteryChanged(percent: Int, charging: Boolean): Boolean =
        settings.claimBatteryBeacon(percent.coerceIn(0, 100), charging)

    suspend fun markBeaconAccepted() = settings.completeBatteryBeacon()

    suspend fun releaseUnsentClaim() = settings.releaseBatteryBeaconClaim()
}
