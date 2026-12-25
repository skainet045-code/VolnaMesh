package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleCapabilitiesTest {
    @Test
    fun turboUsesCodedPhyOnlyWhenBothCapabilitiesAreAvailable() {
        val capable = BleCapabilities(
            codedPhySupported = true,
            extendedAdvertisingSupported = true
        )
        val noCodedPhy = BleCapabilities(
            codedPhySupported = false,
            extendedAdvertisingSupported = true
        )
        val noExtendedAdvertising = BleCapabilities(
            codedPhySupported = true,
            extendedAdvertisingSupported = false
        )

        assertEquals(BleAdvertisementStrategy.CODED_EXTENDED, capable.advertisingStrategy(BleRadioMode.TURBO))
        assertEquals(BleAdvertisementStrategy.EXTENDED_1M, noCodedPhy.advertisingStrategy(BleRadioMode.TURBO))
        assertEquals(BleAdvertisementStrategy.LEGACY, noExtendedAdvertising.advertisingStrategy(BleRadioMode.TURBO))
    }

    @Test
    fun ecoModeNeverRequestsCodedPhy() {
        val capabilities = BleCapabilities(
            codedPhySupported = true,
            extendedAdvertisingSupported = true
        )
        val plan = capabilities.advertisingStrategy(BleRadioMode.ECO)

        assertEquals(BleAdvertisementStrategy.EXTENDED_1M, plan)
        assertFalse(plan == BleAdvertisementStrategy.CODED_EXTENDED)
    }

    @Test
    fun legacyFallbackRemainsAvailableWhenNoExtendedFeaturesExist() {
        val capabilities = BleCapabilities(
            codedPhySupported = false,
            extendedAdvertisingSupported = false
        )
        assertEquals(BleAdvertisementStrategy.LEGACY, capabilities.advertisingStrategy(BleRadioMode.TURBO))
        assertTrue(capabilities.legacyFallbackRequired)
    }
}
