package com.volnamesh.app.core.nostr

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NostrNip17EnvelopeUnwrapperTest {
    private val nip44 = NostrNip44()
    private val senderSecret = secret(1)
    private val recipientSecret = secret(2)
    private val otherSenderSecret = secret(4)
    private val senderPubkey = NostrSchnorr.publicKey(senderSecret).toHex()
    private val recipientPubkey = NostrSchnorr.publicKey(recipientSecret).toHex()

    @Test
    fun unwrapsSignedGiftWrapSealAndCanonicalUnsignedRumor() {
        val gift = createGiftWrap()

        val rumor = unwrap(gift)

        assertNotNull(rumor)
        assertEquals(senderPubkey, rumor?.pubkey)
        assertEquals(14, rumor?.kind)
        assertEquals("hello over NIP-17", rumor?.content)
        assertEquals(recipientPubkey, rumor?.tags?.firstOrNull()?.getOrNull(1))
    }

    @Test
    fun rejectsGiftWrapAddressedToAnotherRecipient() {
        val gift = createGiftWrap(giftRecipientSecret = otherSenderSecret)

        assertNull(unwrap(gift))
    }

    @Test
    fun rejectsSealWhoseSignerDoesNotMatchRumorAuthor() {
        val gift = createGiftWrap(sealSignerSecret = otherSenderSecret)

        assertNull(unwrap(gift))
    }

    @Test
    fun rejectsRumorWhoseRecipientTagDoesNotMatchLocalIdentity() {
        val gift = createGiftWrap(rumorRecipientSecret = otherSenderSecret)

        assertNull(unwrap(gift))
    }

    @Test
    fun rejectsUnsupportedRumorKindEvenWhenEnvelopeIsValid() {
        val gift = createGiftWrap(rumorKind = 1)

        assertNull(unwrap(gift))
    }

    @Test
    fun rejectsRumorThatContainsAForbiddenSignatureField() {
        val gift = createGiftWrap(includeRumorSignature = true)

        assertNull(unwrap(gift))
    }

    @Test
    fun rejectsTamperedRumorEvenWhenEncryptedInsideValidSignedEnvelope() {
        val gift = createGiftWrap(tamperRumorAfterHash = true)

        assertNull(unwrap(gift))
    }

    private fun unwrap(gift: NostrEvent): NostrRumor? =
        NostrNip17EnvelopeUnwrapper.unwrap(gift, recipientPubkey) { payload, peerPubkey ->
            val key = nip44.conversationKey(recipientSecret, peerPubkey.hexToBytes())
            nip44.decrypt(payload, key)
        }

    private fun createGiftWrap(
        sealSignerSecret: ByteArray = senderSecret,
        giftRecipientSecret: ByteArray = recipientSecret,
        rumorRecipientSecret: ByteArray = recipientSecret,
        tamperRumorAfterHash: Boolean = false,
        rumorKind: Int = 14,
        includeRumorSignature: Boolean = false
    ): NostrEvent {
        val rumorRecipient = NostrSchnorr.publicKey(rumorRecipientSecret).toHex()
        val rumorContent = "hello over NIP-17"
        val rumorTags = listOf(listOf("p", rumorRecipient))
        val rumorId = NostrEventCodec.eventId(senderPubkey, 1_700_000_000L, rumorKind, rumorTags, rumorContent)
        val rumorJson = JSONObject()
            .put("id", rumorId)
            .put("pubkey", senderPubkey)
            .put("created_at", 1_700_000_000L)
            .put("kind", rumorKind)
            .put("tags", rumorTags.toJson())
            .put("content", if (tamperRumorAfterHash) "tampered after hashing" else rumorContent)
            .also { if (includeRumorSignature) it.put("sig", "00".repeat(64)) }
            .toString()

        val sealSignerPubkey = NostrSchnorr.publicKey(sealSignerSecret).toHex()
        val sealKey = nip44.conversationKey(sealSignerSecret, NostrSchnorr.publicKey(recipientSecret))
        val encryptedRumor = nip44.encrypt(rumorJson, sealKey, ByteArray(32) { 7 })
        val sealJson = NostrEventCodec.encodeSigned(
            pubkeyHex = sealSignerPubkey,
            createdAtSeconds = 1_700_000_000L,
            kind = 13,
            tags = emptyList(),
            content = encryptedRumor
        ) { id -> NostrSchnorr.sign(id, sealSignerSecret, ByteArray(32)) }

        val ephemeralSecret = secret(3)
        val giftRecipient = NostrSchnorr.publicKey(giftRecipientSecret)
        val giftKey = nip44.conversationKey(ephemeralSecret, giftRecipient)
        val encryptedSeal = nip44.encrypt(sealJson, giftKey, ByteArray(32) { 8 })
        val giftJson = NostrEventCodec.encodeSigned(
            pubkeyHex = NostrSchnorr.publicKey(ephemeralSecret).toHex(),
            createdAtSeconds = 1_700_000_001L,
            kind = 1059,
            tags = listOf(listOf("p", NostrSchnorr.publicKey(giftRecipientSecret).toHex())),
            content = encryptedSeal
        ) { id -> NostrSchnorr.sign(id, ephemeralSecret, ByteArray(32)) }
        return requireNotNull(NostrEventCodec.parseAndVerify(giftJson))
    }

    private fun secret(lastByte: Int): ByteArray = ByteArray(32).also { it[31] = lastByte.toByte() }
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun List<List<String>>.toJson(): JSONArray =
        JSONArray().also { outer ->
            forEach { tag -> outer.put(JSONArray().also { inner -> tag.forEach(inner::put) }) }
        }
}
