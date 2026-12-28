package com.volnamesh.app.core.audio

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PttChannelStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableChannelId = MutableStateFlow(
        preferences.getInt(KEY_CHANNEL_ID, 1).coerceIn(1, 99)
    )
    val channelId: StateFlow<Int> = mutableChannelId.asStateFlow()

    fun setChannelId(channelId: Int) {
        require(channelId in 1..99)
        preferences.edit().putInt(KEY_CHANNEL_ID, channelId).apply()
        mutableChannelId.value = channelId
    }

    private companion object {
        const val PREFERENCES_NAME = "volnamesh_ptt"
        const val KEY_CHANNEL_ID = "selected_channel"
    }
}
