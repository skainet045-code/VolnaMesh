package com.volnamesh.app.core.power

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryOptimizationPolicyTest {
    @Test
    fun recognizesXiaomiRedmiAndPocoByManufacturerOrBrand() {
        assertEquals(BatteryManufacturerFamily.XIAOMI, BatteryOptimizationPolicy.family("Xiaomi", "Redmi"))
        assertEquals(BatteryManufacturerFamily.XIAOMI, BatteryOptimizationPolicy.family("Xiaomi", "POCO"))
        assertEquals(BatteryManufacturerFamily.XIAOMI, BatteryOptimizationPolicy.family("POCO", "POCO"))
    }

    @Test
    fun recognizesHonorAndHuaweiAsOneFamily() {
        assertEquals(BatteryManufacturerFamily.HUAWEI_HONOR, BatteryOptimizationPolicy.family("HUAWEI", "HONOR"))
        assertEquals(BatteryManufacturerFamily.HUAWEI_HONOR, BatteryOptimizationPolicy.family("Honor", "Honor"))
    }

    @Test
    fun recognizesSamsungAndUsesGenericFallbackForOtherBrands() {
        assertEquals(BatteryManufacturerFamily.SAMSUNG, BatteryOptimizationPolicy.family("samsung", "SM-G998B"))
        assertEquals(BatteryManufacturerFamily.GENERIC, BatteryOptimizationPolicy.family("Google", "Pixel"))
    }
}
