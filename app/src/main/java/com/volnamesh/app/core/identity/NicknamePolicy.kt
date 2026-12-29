package com.volnamesh.app.core.identity

/**
 * Nicknames are display labels, not authentication credentials.
 * The Nostr public key remains the stable account identifier.
 */
object NicknamePolicy {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 24

    fun normalize(value: String): String? {
        val nickname = value.trim()
        if (nickname.length !in MIN_LENGTH..MAX_LENGTH) return null
        if (!nickname.first().isLetterOrDigit()) return null
        if (!nickname.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
        return nickname
    }
}
