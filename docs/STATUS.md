# VolnaMesh 1.0.0 — engineering status

Last reviewed: 2026-12-27  
Integration branch: `release/v1.0.0`  
Pull request: [#11](https://github.com/skainet045-code/VolnaMesh/pull/11) — Draft, open, not merged  
Base branch: `main` (must remain unchanged until explicit approval)

## Implemented software areas

- Offline Mesh packet codecs, fragmentation/replay handling, BLE/GATT, Wi-Fi Direct, optional MQTT bridge, Room persistence and AES-GCM payload protection.
- Radio/PTT audio path, ADPCM and conditional Opus path, foreground service, Radar/SOS and four main Compose destinations.
- Separate Nostr internet-messenger transport and Room database; internet DM traffic is not routed through BLE/Wi-Fi Direct/MQTT Mesh.
- Nostr relay pool with parallel WebSocket connections, subscriptions, reconnect/backoff and relay status.
- secp256k1/BIP-340 identity and signatures, NIP-44 v2 encryption, NIP-17/NIP-59 gift-wrapped DMs, legacy NIP-04 receive compatibility.
- Local message history encrypted at rest with Android Keystore-backed AES-GCM.
- Durable Nostr outbox: complete signed encrypted gift-wrap envelope is persisted before send and retried using the same event ID after app restart/reconnect. Initial retry grace prevents the background processor racing the first foreground publish. Positive NIP-01 OK means relay acceptance only.
- Robolectric DAO tests cover outbox persistence, unchanged event JSON/event ID across retries, retry scheduling metadata, accepted-event filtering and duplicate event-ID insertion without replacing the original envelope.

## Known implementation gaps

- Chat UI remains MVP: manual recipient public-key entry and a combined message list; contact list and independent conversation threads are not complete.
- Durable outbox retry is scheduled through WorkManager: an immediate network-constrained run plus a 15-minute periodic run, with exponential backoff. Android force-stop still stops scheduled work until the user launches the app again; WorkManager timing is best-effort.
- Relay ACK state is currently event-level acceptance; full per-relay delivery telemetry and richer permanent/transient rejection classification remain future work.
- Relay history backfill, multi-device history sync, Blossom/NIP-96 media upload, WebRTC calls and complete identity onboarding/backup UI are not complete.
- Mesh and Nostr functionality have not yet been physically validated on multiple Android devices.

## CI and release status

- GitHub Actions passed on exact PR head `cd6b4c2c027c0a5855445a96e8bfb52e2b62bd64` on 2026-12-27: unit tests, lint, debug APK, release APK, release AAB and artifact upload all succeeded. This validates hosted build/test steps only.
- CI can validate compilation, unit tests, lint and artifact generation; it cannot validate actual BLE/Wi-Fi/PTT hardware, audio routing, radio range or live relay interoperability.
- Release signing secrets/keystore are not configured. CI release APK/AAB outputs are unsigned and are not ready for RuStore publication.
- No production release is declared.

## Required validation before release

1. CI on exact PR head: PASSED on `cd6b4c2`; preserve the run as the current hosted validation record.
2. Extend unit tests to cover duplicate event ID handling, positive/negative ACK processing and migration 2→3 (basic DAO persistence/retry/accepted filtering tests are now present).
3. Live Nostr tests against more than one relay, including reconnect and relay rejection.
4. Physical two-device Android test matrix for BLE/GATT, Wi-Fi Direct, PTT, audio, background restrictions and battery behavior.
5. Configure protected release signing secrets outside the repository; build and verify signed APK/AAB.
6. Code review and explicit approval before merging PR #11.

## Safety boundaries

- Never commit keystore files, nsec/private keys, signing passwords or API secrets.
- Do not treat a WebSocket send as relay acceptance, or relay acceptance as recipient delivery.
- Do not route Nostr internet DMs through the offline Mesh transports.
- Do not merge PR #11 or modify `main` without explicit authorization.
