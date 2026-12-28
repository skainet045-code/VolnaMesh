package com.volnamesh.app.core.power

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PowerProfileStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableSelected = MutableStateFlow(readSelected())
    val selected: StateFlow<PowerProfile> = mutableSelected.asStateFlow()

    fun select(profile: PowerProfile) {
        preferences.edit().putString(KEY_SELECTED_PROFILE, profile.name).apply()
        mutableSelected.value = profile
    }

    private fun readSelected(): PowerProfile =
        preferences.getString(KEY_SELECTED_PROFILE, null)
            ?.let { runCatching { PowerProfile.valueOf(it) }.getOrNull() }
            ?: PowerProfile.BALANCED

    private companion object {
        const val PREFERENCES_NAME = "volnamesh_power_profile"
        const val KEY_SELECTED_PROFILE = "selected_profile"
    }
}
