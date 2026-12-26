package com.volnamesh.app.core.power

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

enum class BatteryManufacturerFamily {
    XIAOMI,
    HUAWEI_HONOR,
    SAMSUNG,
    GENERIC
}

enum class BatteryHelperResult {
    ALREADY_EXEMPT,
    OPENED_REQUEST_DIALOG,
    OPENED_SYSTEM_SETTINGS,
    OPENED_OEM_AUTOSTART,
    OPENED_FALLBACK,
    UNAVAILABLE
}

object BatteryOptimizationPolicy {
    fun family(manufacturer: String?, brand: String?): BatteryManufacturerFamily {
        val normalized = listOfNotNull(manufacturer, brand)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        return when {
            listOf("xiaomi", "redmi", "poco", "blackshark").any(normalized::contains) ->
                BatteryManufacturerFamily.XIAOMI
            listOf("huawei", "honor").any(normalized::contains) ->
                BatteryManufacturerFamily.HUAWEI_HONOR
            normalized.contains("samsung") -> BatteryManufacturerFamily.SAMSUNG
            else -> BatteryManufacturerFamily.GENERIC
        }
    }

    fun guidance(family: BatteryManufacturerFamily): String = when (family) {
        BatteryManufacturerFamily.XIAOMI ->
            "Xiaomi / Redmi / POCO: откройте «Безопасность» → «Автозапуск» и разрешите запуск ВолнаMesh. В HyperOS путь может называться «Настройки» → «Приложения» → «Автозапуск в фоне»."
        BatteryManufacturerFamily.HUAWEI_HONOR ->
            "HONOR / Huawei: откройте «Настройки» → «Приложения» → «Запуск приложений» → ВолнаMesh. Отключите «Управлять автоматически» и разрешите автозапуск, косвенный запуск и работу в фоне."
        BatteryManufacturerFamily.SAMSUNG ->
            "Samsung One UI: откройте «Настройки» → «Обслуживание устройства» → «Батарея» → «Ограничения фонового использования». Добавьте ВолнаMesh в «Приложения, которые не переводятся в режим сна»."
        BatteryManufacturerFamily.GENERIC ->
            "В настройках Android откройте «Приложения» → ВолнаMesh → «Батарея» и выберите режим без ограничений, если он доступен."
    }
}

@Singleton
class BatteryOptimizationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val powerManager = context.getSystemService(PowerManager::class.java)

    val manufacturerFamily: BatteryManufacturerFamily
        get() = BatteryOptimizationPolicy.family(android.os.Build.MANUFACTURER, android.os.Build.BRAND)

    val userGuidance: String
        get() = BatteryOptimizationPolicy.guidance(manufacturerFamily)

    fun isIgnoringBatteryOptimizations(): Boolean =
        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * Must be called from a visible Activity after the user taps the helper button.
     * Android may deny this request or not expose the dialog on restricted devices.
     */
    fun requestIgnoreBatteryOptimizations(activity: Activity): BatteryHelperResult {
        if (isIgnoringBatteryOptimizations()) return BatteryHelperResult.ALREADY_EXEMPT
        val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (launch(activity, requestIntent)) return BatteryHelperResult.OPENED_REQUEST_DIALOG

        val settingsIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return if (launch(activity, settingsIntent)) {
            BatteryHelperResult.OPENED_SYSTEM_SETTINGS
        } else {
            openAppDetails(activity)
        }
    }

    /**
     * OEM autostart pages are undocumented and differ by firmware. Try known components,
     * but always keep the in-app instructions and Android app-details fallback available.
     */
    fun openAutostartSettings(activity: Activity): BatteryHelperResult {
        val candidates = when (manufacturerFamily) {
            BatteryManufacturerFamily.XIAOMI -> listOf(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            )
            BatteryManufacturerFamily.HUAWEI_HONOR -> listOf(
                ComponentName(
                    "com.hihonor.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.optimize.process.ProtectActivity"
                )
            )
            BatteryManufacturerFamily.SAMSUNG,
            BatteryManufacturerFamily.GENERIC -> emptyList()
        }

        for (component in candidates) {
            val intent = Intent().setComponent(component)
            if (launch(activity, intent)) return BatteryHelperResult.OPENED_OEM_AUTOSTART
        }

        val batterySettings = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (launch(activity, batterySettings)) return BatteryHelperResult.OPENED_FALLBACK
        return openAppDetails(activity)
    }

    private fun openAppDetails(activity: Activity): BatteryHelperResult {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        return if (launch(activity, intent)) BatteryHelperResult.OPENED_FALLBACK
        else BatteryHelperResult.UNAVAILABLE
    }

    private fun launch(activity: Activity, intent: Intent): Boolean = runCatching {
        activity.startActivity(intent)
        true
    }.getOrDefault(false)
}
