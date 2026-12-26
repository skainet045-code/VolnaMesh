package com.volnamesh.app.data.transport.ble

import android.bluetooth.BluetoothAdapter
import android.os.Build

enum class BleRadioMode { TURBO, ECO }

enum class BleAdvertisementStrategy {
    CODED_EXTENDED,
    EXTENDED_1M,
    LEGACY
}

/**
 * Hardware feature support is recorded independently. A requested TX power/PHY
 * is not a guarantee that the controller will use the requested radio settings.
 */
data class BleCapabilities(
    val codedPhySupported: Boolean,
    val extendedAdvertisingSupported: Boolean
) {
    val legacyFallbackRequired: Boolean
        get() = !codedPhySupported || !extendedAdvertisingSupported

    fun advertisingStrategy(mode: BleRadioMode): BleAdvertisementStrategy = when {
        mode == BleRadioMode.TURBO &&
            codedPhySupported &&
            extendedAdvertisingSupported -> BleAdvertisementStrategy.CODED_EXTENDED

        mode == BleRadioMode.ECO && extendedAdvertisingSupported -> BleAdvertisementStrategy.EXTENDED_1M
        else -> BleAdvertisementStrategy.LEGACY
    }

    companion object {
        fun fromAdapter(adapter: BluetoothAdapter): BleCapabilities {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                return BleCapabilities(
                    codedPhySupported = false,
                    extendedAdvertisingSupported = false
                )
            }
            return BleCapabilities(
                codedPhySupported = adapter.isLeCodedPhySupported,
                extendedAdvertisingSupported = adapter.isLeExtendedAdvertisingSupported
            )
        }
    }
}
