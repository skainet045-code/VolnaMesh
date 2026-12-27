# VolnaMesh 1.0.0 — engineering status

Last reviewed: 2026-12-28  
Integration branch: `release/v1.0.0`  
Current PR head: see the exact head SHA shown on [PR #11](https://github.com/skainet045-code/VolnaMesh/pull/11); CI must be checked against that SHA.  
Pull request: [#11](https://github.com/skainet045-code/VolnaMesh/pull/11) — Draft, open, not merged  
Base branch: `main` — must remain unchanged until explicit approval

## Implemented software areas

- Offline Mesh packet codecs, fragmentation/replay handling, BLE/GATT and Wi-Fi Direct only, Room persistence and AES-GCM payload protection. MQTT is retained as a separate transport implementation but is not registered with Mesh, accepted by MeshRouter, or routed as Mesh traffic.
- Radio/PTT audio path, ADPCM and conditional Opus path, foreground service, Radar/SOS and four main Compose destinations.
- Separate Nostr internet-messenger transport and Room database; internet DM traffic is not routed through BLE/Wi-Fi Direct/MQTT Mesh.
- Nostr relay pool with parallel WebSocket connections, subscriptions, reconnect/backoff, configurable secure WSS relay URLs and relay status in the Internet Messenger UI.
- secp256k1/BIP-340 identity and signatures, NIP-44 v2 encryption, NIP-17/NIP-59 gift-wrapped DMs, legacy NIP-04 receive compatibility, and NIP-19 npub/nsec encoding.
- Local message history encrypted at rest with Android Keystore-backed AES-GCM.
- Durable Nostr outbox: complete signed encrypted gift-wrap envelope is persisted before send and retried using the same event ID after app restart/reconnect. Positive NIP-01 OK means relay acceptance only.
- Robolectric/unit tests cover protocol codecs, crypto, transport policy, persistence, outbox retry behavior and relay URL validation.

## Known implementation gaps

- Chat UI remains MVP: NIP-02 contacts are synced and shown in a contact list; selecting a contact filters local history to that peer. Manual recipient public-key entry remains available. Relay history backfill, full profile metadata/avatars and multi-device history sync are not complete.
- Durable Nostr outbox retries are scheduled through WorkManager from `VolnaMeshApp`: one immediate one-time request and one periodic request (15-minute interval), both requiring a connected network and using exponential backoff. `NostrOutboxWorker` retries the persisted signed event JSON with the same event ID; it marks an item ACCEPTED only after a positive relay OK. This is relay acceptance, not recipient delivery. WorkManager timing is best-effort and may be deferred by Android background/battery constraints; force-stop halts scheduled work until the user launches the app again. `NostrOutboxProcessor` remains a dormant legacy class and is not part of the application runtime.
- Relay ACK state is currently event-level acceptance; full per-relay delivery telemetry and richer permanent/transient rejection classification remain future work.
- Relay history backfill, multi-device history sync, Blossom/NIP-96 media upload, WebRTC calls and complete identity onboarding/backup UI are not complete.
- Mesh and Nostr functionality have not yet been physically validated on multiple Android devices.

## CI and release status

- CI status is evaluated against the exact current HEAD of PR #11. Check the live [PR checks](https://github.com/skainet045-code/VolnaMesh/pull/11) and [GitHub Actions runs](https://github.com/skainet045-code/VolnaMesh/actions); a green run on an older SHA is not evidence for the current branch.
- The workflow covers hosted unit tests, lint, Debug APK, Release APK/AAB build and artifact upload. Hosted success does not validate physical BLE/Wi-Fi/PTT hardware, audio routing, radio range or live relay interoperability.
- Each code or documentation commit that changes the branch head requires its own CI result on that exact head.
- Release signing secrets/keystore were not configured in CI; the generated release APK/AAB are unsigned and are not ready for RuStore publication.
- No production release is declared.

## Required validation before release

1. Live Nostr tests against more than one relay, including reconnect and relay rejection.
2. Physical two-device Android test matrix for BLE/GATT, Wi-Fi Direct, PTT, audio, background restrictions and battery behavior.
3. Configure protected release signing secrets outside the repository; build and verify signed APK/AAB and the signing certificate.
4. Verify RuStore listing, permissions, privacy disclosures, screenshots and all claims against the actual release build.
5. Code review and explicit approval before merging PR #11.

## Safety boundaries

- Never commit keystore files, nsec/private keys, signing passwords or API secrets.
- Do not treat a WebSocket send as relay acceptance, or relay acceptance as recipient delivery.
- Do not route Nostr internet DMs through the offline Mesh transports.
- Do not merge PR #11 or modify `main` without explicit authorization.
