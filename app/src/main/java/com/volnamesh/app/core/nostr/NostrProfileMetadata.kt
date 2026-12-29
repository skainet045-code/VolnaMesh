package com.volnamesh.app.core.nostr

import com.volnamesh.app.core.identity.NicknamePolicy
import org.json.JSONObject

/**
 * Public NIP-01 kind-0 profile metadata.
 *
 * The content is readable by relays and anyone who downloads the event. Never put
 * secrets, private contact details, or private chat data in this document.
 */
object NostrProfileMetadata {
    const val MAX_ABOUT_LENGTH = 160

    fun encode(nickname: String, about: String = ""): String {
        val normalizedNickname = NicknamePolicy.normalize(nickname)
            ?: throw IllegalArgumentException("Nickname must contain 2–24 letters, digits, _ or -")
        val normalizedAbout = about.trim()
        require(normalizedAbout.length <= MAX_ABOUT_LENGTH) {
            "Profile description must be at most $MAX_ABOUT_LENGTH characters"
        }
        return JSONObject()
            .put("name", normalizedNickname)
            .put("display_name", normalizedNickname)
            .put("about", normalizedAbout)
            .toString()
    }
}
