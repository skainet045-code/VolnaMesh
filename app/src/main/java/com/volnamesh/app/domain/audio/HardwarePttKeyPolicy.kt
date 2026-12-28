package com.volnamesh.app.domain.audio

/**
 * Converts raw Android key-down/up pairs into one press/release pair.
 * Android KeyEvent action values are stable: ACTION_DOWN=0, ACTION_UP=1.
 */
enum class PttHardwareKey {
    VOLUME_UP,
    VOLUME_DOWN,
    HEADSET
}

enum class PttKeyAction {
    START,
    STOP
}

class HardwarePttKeyPolicy {
    private var activeKey: PttHardwareKey? = null

    @Synchronized
    fun onKey(key: PttHardwareKey, action: Int, repeatCount: Int): PttKeyAction? {
        return when (action) {
            ACTION_DOWN -> {
                if (repeatCount != 0 || activeKey != null) {
                    null
                } else {
                    activeKey = key
                    PttKeyAction.START
                }
            }
            ACTION_UP -> {
                if (activeKey == key) {
                    activeKey = null
                    PttKeyAction.STOP
                } else {
                    null
                }
            }
            else -> null
        }
    }

    @Synchronized
    fun reset(): PttKeyAction? {
        if (activeKey == null) return null
        activeKey = null
        return PttKeyAction.STOP
    }

    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
    }
}
