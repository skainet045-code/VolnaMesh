package com.volnamesh.app.core.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NicknamePolicyTest {
    @Test
    fun trimsWhitespaceAndAcceptsUnicodeLettersAndDigits() {
        assertEquals("Волна42", NicknamePolicy.normalize("  Волна42  "))
    }

    @Test
    fun acceptsUnderscoreAndHyphen() {
        assertEquals("mesh_user-7", NicknamePolicy.normalize("mesh_user-7"))
    }

    @Test
    fun rejectsTooShortOrTooLongNicknames() {
        assertNull(NicknamePolicy.normalize("a"))
        assertNull(NicknamePolicy.normalize("a".repeat(25)))
    }

    @Test
    fun rejectsWhitespaceAndUnsupportedPunctuation() {
        assertNull(NicknamePolicy.normalize("two words"))
        assertNull(NicknamePolicy.normalize("user.name"))
        assertNull(NicknamePolicy.normalize("_startsWithSymbol"))
    }

    @Test
    fun rejectsBlankNickname() {
        assertNull(NicknamePolicy.normalize("   "))
    }
}
