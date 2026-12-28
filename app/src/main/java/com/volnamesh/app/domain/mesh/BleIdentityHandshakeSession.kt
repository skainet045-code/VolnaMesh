package com.volnamesh.app.domain.mesh

/**
 * Bounded, transport-independent state machine for one BLE identity handshake.
 *
 * The caller owns GATT I/O and must call [acceptPeerHello] and
 * [acceptPeerProof] only with data received from the same live connection.
 * Packet routing must remain disabled until [isAuthenticated] becomes true.
 */
class BleIdentityHandshakeSession(
    val localRole: BleHandshakeRole,
    val localHello: BleIdentityHello,
    private val serviceUuid: java.util.UUID,
    private val startedAtEpochMillis: Long,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
) {
    enum class State {
        WAITING_FOR_PEER_HELLO,
        WAITING_FOR_PEER_PROOF,
        AUTHENTICATED,
        REJECTED,
        EXPIRED
    }

    @Volatile
    var state: State = State.WAITING_FOR_PEER_HELLO
        private set

    private var peerHello: BleIdentityHello? = null
    private var localProofCreated = false
    private var peerProofAccepted = false

    val isAuthenticated: Boolean
        get() = state == State.AUTHENTICATED

    init {
        require(startedAtEpochMillis > 0)
        require(timeoutMillis in 1_000L..MAX_TIMEOUT_MILLIS)
        require(BleIdentityHandshakeV2.verifyHello(localHello)) {
            "Local BLE identity hello is invalid"
        }
    }

    @Synchronized
    fun acceptPeerHello(encodedHello: ByteArray, nowEpochMillis: Long): Boolean {
        if (!canContinue(nowEpochMillis)) return false
        if (state != State.WAITING_FOR_PEER_HELLO) return reject()
        val decoded = runCatching { BleIdentityHandshakeV2.decodeHello(encodedHello) }
            .getOrElse { return reject() }
        if (!BleIdentityHandshakeV2.verifyHello(decoded)) return reject()
        if (decoded.fullNodeId == localHello.fullNodeId) return reject()
        if (decoded.nonce.contentEquals(localHello.nonce)) return reject()
        peerHello = decoded
        state = State.WAITING_FOR_PEER_PROOF
        return true
    }

    /**
     * Creates this side's role-bound proof. The supplied signer should use the
     * device's non-exportable Keystore private key.
     */
    @Synchronized
    fun createLocalProof(sign: (ByteArray) -> ByteArray, nowEpochMillis: Long): ByteArray? {
        if (!canContinue(nowEpochMillis)) return null
        val remote = peerHello ?: return null
        if (localProofCreated) return null
        val initiator = if (localRole == BleHandshakeRole.INITIATOR) localHello else remote
        val responder = if (localRole == BleHandshakeRole.RESPONDER) localHello else remote
        val message = BleIdentityHandshakeV2.signingBytes(
            serviceUuid, initiator, responder, localRole
        )
        val signature = runCatching { sign(message) }.getOrElse {
            reject()
            return null
        }
        val proof = runCatching {
            BleIdentityProof(localRole, signature)
        }.getOrElse {
            reject()
            return null
        }
        localProofCreated = true
        updateAuthenticatedState()
        return BleIdentityHandshakeV2.encodeProof(proof)
    }

    @Synchronized
    fun acceptPeerProof(encodedProof: ByteArray, nowEpochMillis: Long): Boolean {
        if (!canContinue(nowEpochMillis)) return false
        val remote = peerHello ?: return reject()
        if (peerProofAccepted) return reject()
        val proof = runCatching { BleIdentityHandshakeV2.decodeProof(encodedProof) }
            .getOrElse { return reject() }
        val peerRole = if (localRole == BleHandshakeRole.INITIATOR) {
            BleHandshakeRole.RESPONDER
        } else {
            BleHandshakeRole.INITIATOR
        }
        val initiator = if (localRole == BleHandshakeRole.INITIATOR) localHello else remote
        val responder = if (localRole == BleHandshakeRole.RESPONDER) localHello else remote
        if (!BleIdentityHandshakeV2.verifyProof(
                proof,
                peerRole,
                serviceUuid,
                initiator,
                responder,
                remote.encodedPublicKey
            )
        ) return reject()
        peerProofAccepted = true
        updateAuthenticatedState()
        return true
    }

    @Synchronized
    fun expireIfTimedOut(nowEpochMillis: Long): Boolean {
        if (state == State.AUTHENTICATED || state == State.REJECTED ||
            state == State.EXPIRED
        ) return state == State.EXPIRED
        if (nowEpochMillis < startedAtEpochMillis ||
            nowEpochMillis - startedAtEpochMillis > timeoutMillis
        ) {
            state = State.EXPIRED
            peerHello = null
            return true
        }
        return false
    }

    private fun canContinue(nowEpochMillis: Long): Boolean {
        if (state == State.AUTHENTICATED || state == State.REJECTED ||
            state == State.EXPIRED
        ) return false
        if (expireIfTimedOut(nowEpochMillis)) return false
        return true
    }

    private fun reject(): Boolean {
        state = State.REJECTED
        peerHello = null
        return false
    }

    private fun updateAuthenticatedState() {
        if (localProofCreated && peerProofAccepted) {
            state = State.AUTHENTICATED
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 10_000L
        const val MAX_TIMEOUT_MILLIS = 30_000L
    }
}
