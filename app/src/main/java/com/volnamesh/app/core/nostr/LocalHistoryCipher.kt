package com.volnamesh.app.core.nostr

/** Device-local authenticated encryption for persisted chat secrets. */
interface LocalHistoryCipher {
    fun encryptLocalHistory(plaintext: String): String
    fun decryptLocalHistory(payload: String): String
}
