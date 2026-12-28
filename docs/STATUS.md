# VolnaMesh 1.0.0 — engineering status

Last reviewed: 2026-12-28  
Default branch: `main`  
Main commit before this status refresh: [`42c655f`](https://github.com/skainet045-code/VolnaMesh/commit/42c655fcbb089a18481a9ad63d8e81d28dc5c9fa)

## Integration status

- [PR #11](https://github.com/skainet045-code/VolnaMesh/pull/11) — merged; integration work is on `main`.
- [PR #12](https://github.com/skainet045-code/VolnaMesh/pull/12) — merged; documentation synchronization.
- [PR #14](https://github.com/skainet045-code/VolnaMesh/pull/14) — merged; Android CI now rejects partially configured release-signing secrets.
- PR #14 and PR #15 workflows completed successfully on their respective PR heads: unit tests, lint, Debug APK, Release APK, Release AAB, and artifact upload. Signing preparation was skipped because production signing secrets are absent. These release artifacts are unsigned.
- A successful hosted build is not hardware validation and does not establish release readiness.

## Implemented software areas

- Offline Mesh packet codecs, fragmentation/replay handling, BLE/GATT and Wi-Fi Direct, Room persistence and AES-GCM payload protection.
- Radio/PTT audio path, ADPCM, foreground service, Radar/SOS and Compose destinations.
- Separate Nostr internet-messenger transport and Room database; Nostr DM traffic is not routed through BLE, Wi-Fi Direct or MeshRouter.
- Nostr relay pool with WebSocket connections, subscriptions, reconnect/backoff and configurable secure WSS relay URLs.
- secp256k1/BIP-340 identity and signatures, NIP-44 v2 encryption, NIP-17/NIP-59 gift-wrapped DMs, legacy NIP-04 receive compatibility and NIP-19 encoding.
- Durable Nostr outbox persists the signed encrypted envelope before send and retries the same event ID after restart/reconnect. Positive NIP-01 OK means relay acceptance, not recipient delivery.
- MQTT code is retained legacy implementation and is not an active Mesh transport or user-facing bridge.

## Known implementation gaps

- Nostr chat UI remains MVP. Relay history backfill, full profile metadata/avatars and multi-device history sync are incomplete.
- Relay ACK state is event-level acceptance; detailed per-relay telemetry and richer permanent/transient rejection classification remain future work.
- Blossom/NIP-96 media upload, WebRTC calls and complete identity onboarding/backup UI are incomplete.
- Mesh and Nostr have not yet been physically validated across multiple Android devices.

## Required validation before release

1. **Android hardware:** test BLE/GATT discovery, reconnect and delivery; Wi-Fi Direct group formation/recovery; Coded PHY fallback; PTT/headsets/audio routing; screen-off/background/Doze/battery/process recreation; permissions and Android 8–15 across at least two OEM families. Record device models, OS builds, logs and reproducible results.
2. **Nostr interoperability:** test live relays for WebSocket reconnect, timeout, rejection and duplicates; verify NIP-01 acceptance semantics; test NIP-17/NIP-59 with an independent client; verify outbox persistence/retry after restart and network loss.
3. **Production signing:** create and securely back up the production keystore outside the repository. Configure all four protected GitHub Actions secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Build signed APK/AAB and verify the signing certificate/fingerprint.
4. **Distribution:** review RuStore listing, permissions, privacy disclosures, screenshots and claims against the actual signed release build.
5. Attach signed artifacts and validation evidence to the release. Do not declare 1.0.0 publishable until all gates above are evidenced.

## Safety boundaries

- Never commit keystore files, nsec/private keys, signing passwords or API secrets.
- Never treat WebSocket send as relay acceptance or relay acceptance as recipient delivery.
- Never route Nostr internet DMs through offline Mesh transports.
- Hosted CI cannot validate radio range, microphone/speaker hardware, headset routing, OEM background behavior or live relay interoperability.
- Do not claim production signing, hardware validation, Nostr interop validation or RuStore approval until actually completed.
