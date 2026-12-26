# VolnaMesh Node Identity v2 — Design

Status: experimental migration groundwork is partially implemented; production packet routing remains on MeshPacket v1 with 64-bit hexadecimal node IDs.
Branch: `stage-5a-ptt-radar-ui`.
The isolated v2 codecs and BLE mutual-authentication handshake are present in the branch, but MeshPacket v2 is not enabled for production routing.

## Goals

- Increase the cryptographic node fingerprint from 64 to 128 bits.
- Preserve the compact 8-byte BLE discovery payload where the legacy advertising budget requires it.
- Avoid silently treating a short BLE hint as an authenticated identity.
- Permit mixed-version networks during migration without truncating a v2 identity into an ambiguous v1 identity.
- Keep existing packet encryption, replay protection, Room history, and direct-message routing coherent.

## Identity representation

Derive one canonical 128-bit identity:

`fullNodeId = lowercaseHex(SHA-256(X.509-encoded EC P-256 public key)[0..15])`

The canonical v2 ID is exactly 32 lowercase hexadecimal characters (16 bytes).

The BLE discovery hint remains 8 bytes and is defined as the first 8 bytes of the canonical v2 ID. It is a lossy discovery hint only. It MUST NOT be used as a unique database key, a recipient address, a signature identity, or an authorization decision.

The v1 legacy ID is the same 8-byte prefix, preserving the current derivation and allowing a device to expose its legacy address while negotiating with v1 peers. A collision between two full IDs with the same prefix must be treated as an ambiguous hint, never resolved by selecting the first peer.

## Wire protocol

### MeshPacket v1

- Keep the existing VMSH version 1 encoding and 8-byte node IDs unchanged.
- Continue to accept v1 packets during the compatibility window.
- Never put a 32-character v2 ID into a v1 sender/recipient field by truncation.

### MeshPacket v2

- Use the existing VMSH magic with version byte 2.
- Encode sender and recipient as fixed 16-byte binary IDs; reserve a distinct recipient-kind byte for broadcast rather than the string `*`.
- Preserve packet UUID, channel, TTL, payload type, timestamp, nonce, ciphertext bounds, and strict trailing-byte rejection.
- Version 2 must be rejected by v1 decoders; no silent downgrade or reinterpretation.
- Packet encryption AAD must bind the wire protocol version and the complete 128-bit sender/recipient identities. TTL remains excluded because relay decrements it.

### Signed SOS

- Introduce VMS2 signed SOS envelope version 2 with 16-byte sender identity and the same packet UUID/channel/location/time binding.
- Verify that the embedded P-256 public key hashes to the full 128-bit ID.
- Keep VMS1 verification only for explicitly negotiated v1 peers during migration; never accept VMS1 as proof of a v2 identity.
- Apply the existing SOS freshness policy after signature verification.

## BLE discovery and authenticated peer resolution

- Keep the legacy 8-byte hint in the BLE service-data payload to fit the legacy advertising/scan-response budget.
- The hint is explicitly untrusted and may collide or be spoofed.
- On GATT connection, exchange protocol capabilities and full public-key-derived identity using a bounded, versioned handshake.
- Require a challenge/response signed by the peer's Android Keystore P-256 key before binding the GATT connection to a full node ID.
- Bind the handshake transcript to both nonces, both full node IDs, negotiated protocol version, and the GATT service UUID.
- Apply strict handshake timeout, maximum frame size, replay protection, and per-connection state. A failed or unsupported handshake must not be surfaced as an authenticated peer.
- Legacy peers can remain visible as unverified v1 peers; they must not be promoted to verified v2 identity based on the 8-byte hint.

## Persistence and migration

- Add a Room schema migration before persisting v2 identity references.
- Store canonical full IDs in new columns/tables; do not overwrite historical v1 sender/recipient strings in place.
- Add an explicit protocol-version field to persisted packet metadata or derive it from the encoded packet version.
- Keep packet UUID uniqueness and replay fingerprints version-aware. Replay fingerprints must include the complete encoded authenticated packet identity but ignore mutable TTL as the current store does.
- Direct conversations must use canonical full IDs for v2. Historical v1 conversations remain addressable and visibly marked legacy until the user rebinds a verified peer.
- Never automatically merge two v1 contacts solely because their short IDs collide with a v2 prefix.
- On reinstall or device migration, Android Keystore may generate a new key and therefore a new identity. Provide a peer re-verification / re-invite flow; do not promise cloud-restored identity continuity.

## Mixed-version policy

- Capability negotiation occurs before selecting packet format.
- Use v2 only when the remote peer has completed the authenticated v2 handshake.
- Use v1 only for explicitly identified legacy peers and only with the legacy 64-bit address.
- Broadcast routing may carry both protocol encodings during the transition only if duplicate delivery is prevented by a shared logical message ID and replay policy.
- Never downgrade an authenticated v2 session after a handshake failure without surfacing the downgrade and re-establishing a fresh legacy session.

## Rollout sequence

1. Add pure domain types and tests for 128-bit canonical IDs and 64-bit BLE hints; no production wire changes.
2. Add MeshPacket v2 codec with strict v1/v2 golden vectors and malformed-input tests.
3. Add v2 AES-GCM AAD binding and Room migration/replay-store tests.
4. Add signed SOS VMS2 codec and mixed VMS1/VMS2 policy tests.
5. Implement BLE authenticated GATT capability/key challenge handshake.
6. Implement peer directory, collision handling, private-chat rebind, and legacy UI labels.
7. Enable v2 behind a capability gate; observe CI and conduct multi-device testing before defaulting to v2.

## Explicit non-goals for the first migration

- No claim that BLE advertisements are authenticated.
- No automatic key rotation, revocation, or global trust directory.
- No silent migration of legacy contacts to full IDs.
- No truncation-based fallback for direct messages.
- No claim of physical range guarantees from BLE Coded PHY.

## Acceptance criteria

- Existing v1 codec vectors remain byte-for-byte unchanged.
- A v2 full ID has 128 bits and its BLE hint has exactly 64 bits.
- Two different full IDs sharing the same BLE hint are represented as ambiguous, not merged.
- V1 decoders reject v2 packets and v2 decoders reject malformed/unknown versions.
- Signatures cannot be moved across sender IDs, packet UUIDs, channels, or protocol versions.
- Room migration preserves existing history and replay protection.
- Authenticated GATT identity is based on a challenge signed by the corresponding private key, never on advertisement data.
- Unit tests, lint, debug/release builds, and multi-device interoperability checks pass before release.


## Implementation progress (2026-12-26)

- Added `MeshPacketV2` and `MeshPacketV2Codec` as an isolated experimental codec.
- V2 carries a 128-bit sender ID and an explicit recipient-kind byte; unicast carries a 128-bit recipient ID, while broadcast carries no recipient ID bytes.
- Added a fixed golden wire vector and tests for broadcast/unicast, malformed identity, invalid recipient kind, wrong version, truncation, trailing bytes, and strict v1/v2 separation.
- Added a v1 golden wire-vector regression test to lock the legacy encoding byte-for-byte.
- Added isolated `MeshPacketV2Encryption`: AES-GCM AAD binds the VMSH v2 marker/version, packet UUID, full sender/recipient IDs, recipient kind, channel, payload type, and timestamp. TTL is intentionally excluded so relays can decrement it. Tests cover round-trip, TTL forwarding, and tampering with authenticated fields.
- Added `MeshPacketV2Fingerprint` and a separate `MeshPacketV2ReplayStore` contract. The fingerprint includes the VMSH v2 marker/version, full identities, recipient kind, UUID, immutable header, nonce, and ciphertext; TTL is excluded. `RoomMeshPacketV2ReplayStore` reuses the bounded Room fingerprint table and is registered in Hilt. Tests cover TTL retransmission, content changes, and store recreation.
- The production `MeshPacket`, v1 codec, transport routing, encryption AAD, Room schema, and BLE advertisements remain unchanged. The application does not send or receive v2 packets yet. The existing Room 1→2 migration already creates the replay fingerprint table; no new schema migration is required for this isolated store.
- CI for the latest changes is still running; do not treat these tests as passed until the corresponding workflow runs complete.
- Next gates before any runtime rollout: verify Room migration on actual Android SQLite/Room, implement SOS VMS2, BLE capability negotiation and authenticated identity exchange, then multi-device compatibility tests.


## SOS VMS2 isolated implementation progress

- Added `SignedSosEnvelopeV2` and `SignedSosEnvelopeV2Codec` as a separate domain codec. VMS2 uses 16-byte/128-bit canonical sender identity, a distinct `VolnaMesh:SOS:v2` signature domain, and binds full sender ID, packet UUID, channel, and encoded location/timestamp.
- Verification requires the SHA-256/128 public-key fingerprint to equal the full sender ID and requires EC P-256 before signature verification.
- Decoder applies strict size/length/trailing-byte checks and accepts only VMS2/version 2. V1 is not silently interpreted as V2.
- Added tests for valid signatures, V1/V2 version separation, sender fingerprint, packet/channel binding, tampered location, truncated payload, and trailing bytes.
- This remains an isolated codec: production RadarViewModel still sends and receives VMS1 with 64-bit IDs. No automatic fallback or downgrade is implemented. A future negotiated rollout must choose exactly one version per peer/session and must not accept V1 as a fallback after a V2 authentication failure.


## BLE authenticated handshake primitives (isolated)

- Added `BleIdentityHello` / `BleIdentityProof` and strict VMH2/VMP2 codecs.
- A hello carries the canonical 128-bit node ID, bounded X.509 public key, and a 32-byte per-connection nonce. Verification checks the full ID fingerprint and EC P-256 key parameters; advertisement hints are not accepted as identity proof.
- Both peers sign the same transcript with role separation. The transcript binds the BLE service UUID, protocol version, initiator and responder full IDs, both public keys, both nonces, and the signer role.
- Proof verification checks the expected role and exact public key. Changing either nonce, service UUID, role, or signer key invalidates the proof. Fresh nonces must be generated for every GATT connection by the future transport integration.
- Added tests for mutual proofs, identity spoofing, wrong key, wrong role, altered nonce, wrong service UUID, and malformed/truncated hello/proof frames.
- This is protocol/domain groundwork only. `BleMeshTransport` still connects GATT peers using the legacy packet characteristic without running this handshake. Such peers remain unverified; the transport must not label them authenticated or route v2 direct messages to them until a bounded handshake state machine is integrated and tested.


## BLE handshake session state machine

- Added `BleIdentityHandshakeSession`, a transport-independent, synchronized state machine for a single GATT connection.
- States are `WAITING_FOR_PEER_HELLO`, `WAITING_FOR_PEER_PROOF`, `AUTHENTICATED`, `REJECTED`, and `EXPIRED`.
- A peer hello is accepted only when its full public-key fingerprint and P-256 key validate, its node ID differs from the local node, and its 32-byte nonce differs from the local nonce.
- Each side creates exactly one role-bound local proof using a caller-supplied signer (intended to be `NodeIdentityStore.signWithDeviceKey`) and verifies the other side's proof against the remote public key.
- Authentication is reached only after both local proof creation and peer proof verification. A rejected/expired session cannot be retried; duplicate local proofs are refused.
- Default handshake deadline is 10 seconds, configurable only up to 30 seconds. The caller must enforce this deadline and close the associated GATT connection on rejection/expiry.
- This remains a domain state machine, not yet wired to Android GATT callbacks or packet routing. Until that integration is complete, existing BLE peers must be treated as unauthenticated. No production transport behavior is changed in this increment.


## Android GATT mutual identity handshake integration

- `BleMeshTransport` registers a dedicated read/write identity characteristic next to the existing packet-write characteristic. Packet fragment encoding remains unchanged.
- The GATT server creates one VMH2 hello per connection, using its Android Keystore public key and a fresh 32-byte `SecureRandom` nonce. The exact hello is retained and reused in the responder transcript; it is not regenerated during proof processing.
- The GATT client reads the server hello, creates its own fresh hello, and writes it. The server verifies the client hello and returns its role-bound VMP2 proof on the next characteristic read.
- The client verifies the server proof, writes its own proof, and becomes locally authenticated only after the GATT write response succeeds. The server becomes authenticated only after it verifies that client proof.
- Client-side incomplete handshakes have a 10-second timeout. Server-side incomplete sessions are expired by the peer-expiry loop. Disconnect/stop clears per-connection session material.
- Outbound packet fragments are sent only to authenticated client-side peers. The GATT server rejects inbound packet fragments until that address has completed the responder-side proof check. Authenticated peer counts exclude unauthenticated/legacy GATT links.
- A peer without the identity characteristic may still establish a legacy GATT connection, but packet exchange is deliberately disabled for that link; there is no silent unauthenticated fallback.
- The domain state machine tests cover role-bound mutual proof, nonce/transcript binding, spoofed IDs, timeout, and replay/duplicate proof rejection. GitHub Actions must still pass for the integrated Android transport code.
- Physical two-device validation remains outstanding. This integration is not yet proven across OEM Bluetooth stacks or real radio conditions. Identity-control writes now use a bounded `VI`-magic fragment envelope (11-byte header, transfer ID, ordered fragment index/count, total length, CRC32) so each write fits the negotiated ATT MTU, including the 23-byte minimum. The client sends one acknowledged fragment at a time; the server reassembles per peer with a 512-byte cap, 64-fragment cap, duplicate checks, CRC validation, and monotonic timeout cleanup. Server identity reads use Android's offset-aware GATT read-response API with the complete characteristic value and requested offset, allowing the Android GATT stack to perform Read Blob responses according to the negotiated ATT MTU. Long-read interoperability still requires device testing. Physical two-device validation remains outstanding, so do not claim device-level verification.
