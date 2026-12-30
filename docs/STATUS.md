# VolnaMesh 1.0.0 — engineering status

Last reviewed: 2026-12-30  
Default branch: `main`  
Reviewed main commit: [`fb4847c`](https://github.com/skainet045-code/VolnaMesh/commit/fb4847c657288835c8bcb7cdcdbdee5acb503105)

## Integration status

- [PR #11](https://github.com/skainet045-code/VolnaMesh/pull/11) — merged; application integration is on `main`.
- [PR #12](https://github.com/skainet045-code/VolnaMesh/pull/12) — merged; documentation synchronization.
- [PR #14](https://github.com/skainet045-code/VolnaMesh/pull/14) — merged; Android CI rejects partially configured release-signing secrets.
- [PR #62](https://github.com/skainet045-code/VolnaMesh/pull/62) — merged; AES-256-GCM group-message encryption primitive.
- [PR #63](https://github.com/skainet045-code/VolnaMesh/pull/63) — merged; group epoch-key management/distribution and encrypted group-text integration.
- [PR #64](https://github.com/skainet045-code/VolnaMesh/pull/64) — merged; invalid imported epoch-key buffers are cleared, with regression coverage.
- [PR #65](https://github.com/skainet045-code/VolnaMesh/pull/65) — open at the time of this review; adds negative NIP-59 rumor tests. Do not treat it as part of `main` until merged.
- Hosted CI runs unit tests, lint, Debug APK, Release APK and Release AAB. Unsigned release artifacts are not publishable. Check the exact commit's [Actions runs](https://github.com/skainet045-code/VolnaMesh/actions) before relying on a result.
- A successful hosted build is not hardware validation and does not establish release readiness.

## Implemented software areas

- Offline Mesh packet codecs, fragmentation/replay handling, BLE/GATT and Wi-Fi Direct, Room persistence and AES-GCM payload protection.
- Radio/PTT audio path, ADPCM, foreground service, Radar/SOS and Compose destinations.
- Separate Nostr internet-messenger transport and Room database; Nostr DM traffic is not routed through BLE, Wi-Fi Direct or MeshRouter.
- Nostr relay pool with WebSocket connections, subscriptions, reconnect/backoff and configurable secure WSS relay URLs.
- secp256k1/BIP-340 identity and signatures, NIP-44 v2 encryption, NIP-17/NIP-59 gift-wrapped DMs, legacy NIP-04 receive compatibility and NIP-19 encoding.
- Durable Nostr outbox persists the signed encrypted envelope before send and retries the same event ID after restart/reconnect. Positive NIP-01 OK means relay acceptance, not recipient delivery.
- Group text uses AES-256-GCM with managed epoch keys. Per-member NIP-17 distribution is implemented; this does not provide forward secrecy or revoke ciphertext already queued under an earlier epoch.
- MQTT code is retained legacy implementation and is not an active Mesh transport or user-facing bridge.

## Known implementation gaps

- Nostr chat UI remains MVP. Relay history backfill, full profile metadata/avatars and multi-device history sync are incomplete.
- Group media encryption, group history synchronization, and group delivery/read receipts are not implemented.
- Group epoch-key rotation does not provide forward secrecy; old ciphertext already queued or copied cannot be cryptographically revoked.
- Relay ACK state is event-level acceptance; detailed per-relay telemetry and richer permanent/transient rejection classification remain future work.
- Blossom/NIP-96 media upload, WebRTC calls and complete identity onboarding/backup UI are incomplete.
- Mesh and Nostr have not yet been physically validated across multiple Android devices.

## Required validation before release

1. **Android hardware:** test BLE/GATT discovery, reconnect and delivery; Wi-Fi Direct group formation/recovery; Coded PHY fallback; PTT/headsets/audio routing; screen-off/background/Doze/battery/process recreation; permissions and Android 8–15 across at least two OEM families. Record device models, OS builds, logs and reproducible results.
2. **Nostr interoperability:** test live relays for WebSocket reconnect, timeout, rejection and duplicates; verify NIP-01 acceptance semantics; test NIP-17/NIP-59 with an independent client; verify outbox persistence/retry after restart and network loss.
3. **Group security:** test epoch-key distribution and import across independent devices, membership changes, invalid key rejection/zeroization, ciphertext tampering and replay. Document the lack of forward secrecy until a ratcheting design is implemented.
4. **Production signing:** create and securely back up the production keystore outside the repository. Configure all four protected GitHub Actions secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Build signed APK/AAB and verify the signing certificate/fingerprint.
5. **Distribution:** review RuStore listing, permissions, privacy disclosures, screenshots and claims against the actual signed release build.
6. Attach signed artifacts and validation evidence to the release. Do not declare 1.0.0 publishable until all gates above are evidenced.

## Safety boundaries

- Never commit keystore files, nsec/private keys, signing passwords or API secrets.
- Never treat WebSocket send as relay acceptance or relay acceptance as recipient delivery.
- Never route Nostr internet DMs through offline Mesh transports.
- Hosted CI cannot validate radio range, microphone/speaker hardware, headset routing, OEM background behavior or live relay interoperability.
- Do not claim production signing, hardware validation, Nostr interop validation or RuStore approval until actually completed.
