package com.volnamesh.app.data.transport.ble

/**
 * Bounds automatic GATT reconnect attempts per address.
 * Scan callbacks can be frequent, so failed peers must not trigger a connect storm.
 */
internal class BleReconnectBackoff(
    private val initialDelayMillis: Long = 1_000L,
    private val maximumDelayMillis: Long = 30_000L
) {
    private data class RetryState(
        val failures: Int,
        val retryAtElapsedMillis: Long
    )

    private val states = HashMap<String, RetryState>()

    init {
        require(initialDelayMillis > 0L)
        require(maximumDelayMillis >= initialDelayMillis)
    }

    @Synchronized
    fun canAttempt(address: String, nowElapsedMillis: Long): Boolean {
        require(address.isNotBlank())
        require(nowElapsedMillis >= 0L)
        return nowElapsedMillis >= (states[address]?.retryAtElapsedMillis ?: 0L)
    }

    @Synchronized
    fun recordFailure(address: String, nowElapsedMillis: Long) {
        require(address.isNotBlank())
        require(nowElapsedMillis >= 0L)
        val failures = ((states[address]?.failures ?: 0) + 1).coerceAtMost(30)
        var delay = initialDelayMillis
        repeat(failures - 1) {
            delay = (delay * 2L).coerceAtMost(maximumDelayMillis)
        }
        states[address] = RetryState(
            failures = failures,
            retryAtElapsedMillis = nowElapsedMillis + delay.coerceAtMost(maximumDelayMillis)
        )
    }

    @Synchronized
    fun recordSuccess(address: String) {
        states.remove(address)
    }

    @Synchronized
    fun clear() {
        states.clear()
    }
}
