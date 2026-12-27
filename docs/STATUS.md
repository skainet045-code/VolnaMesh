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

- Chat UI remains MVP: manual recipient public-key entry and a combined message list; contact list and independent conversation threads are not complete.
- Durable Nostr outbox retries are scheduled through WorkManager from `VolnaMeshApp`: one immediate one-time request and one periodic request (15-minute interval), both requiring a connected network and using exponential backoff. `NostrOutboxWorker` retries the persisted signed event JSON with the same event ID; it marks an item ACCEPTED only after a positive relay OK. This is relay acceptance, not recipient delivery. WorkManager timing is best-effort and may be deferred by Android background/battery constraints; force-stop halts scheduled work until the user launches the app again.
- Relay ACK state is currently event-level acceptance; full per-relay delivery telemetry and richer permanent/transient rejection classification remain future work.
- Relay history backfill, multi-device history sync, Blossom/NIP-96 media upload, WebRTC calls and complete identity onboarding/backup UI are not complete.
- Mesh and Nostr functionality have not yet been physically validated on multiple Android devices.

## CI and release status

- GitHub Actions run [#52173514897](https://github.com/skainet045-code/VolnaMesh/actions/runs/52173514897) completed with `success` on exact PR head `17c25f09ed27b32d28b202affa3993ee029799f6` on 2026-12-27.
- Passed hosted steps: `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, `:app:bundleRelease` and artifact upload. The release-keystore step was skipped because signing secrets were not configured.
- Artifact [VolnaMesh-apks](https://api.github.com/repos/skainet045-code/VolnaMesh/actions/artifacts/18002105614/zip) was uploaded successfully (132,012,845 bytes; retention through 2027-01-10). Artifact [VolnaMesh-lint-report](https://api.github.com/repos/skainet045-code/VolnaMesh/actions/artifacts/18000279464/zip) was also uploaded (44,431 bytes; retention through 2027-01-03).
- This successful run validates hosted tests, lint and APK/AAB build for the stated HEAD only. It does not validate physical BLE/Wi-Fi/PTT hardware, audio routing, radio range or live relay interoperability.
- CI validates hosted compilation, unit tests, lint and artifact generation only. It does not validate actual BLE/Wi-Fi/PTT hardware, audio routing, radio range or live relay interoperability.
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
