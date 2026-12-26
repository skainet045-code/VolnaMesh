# Hybrid Transport and PTT Audio Implementation Plan

> **For agentic workers:** Execute task-by-task. This task uses GitHub-only tooling; the feature branch provides isolation and GitHub Actions is the remote verification environment.

**Goal:** Реализовать offline-first Mesh transport (BLE, Wi-Fi Direct, optional public MQTT bridge), закрытые каналы и streaming PTT audio.

**Architecture:** MeshRouter принимает и дедуплицирует пакет, затем пересылает его во все доступные транспорты, кроме входящего, с уменьшением TTL. HybridTransportManager владеет lifecycle транспортов. MQTT несёт Mesh ciphertext и является best-effort; PTT audio использует IMA ADPCM с короткими фреймами.

**Tech Stack:** Kotlin, Coroutines/Flow/StateFlow, Android Bluetooth LE, WifiP2pManager, ConnectivityManager, Android Keystore, AES-GCM/PBKDF2/HMAC, Eclipse Paho Java Client 1.2.5, AudioRecord/AudioTrack, JUnit 4.

**Spec:** docs/superpowers/specs/2026-12-25-volnamesh-stage3-4-hybrid-ptt-design.md

## Global Constraints
- JDK 17; compileSdk/targetSdk 35; minSdk 26; AGP 8.13.2; Kotlin 2.2.21.
- Preserve MeshPacket wire values 1–5; add PTT_AUDIO=6 and VOICE_NOTE=7 only.
- BLE Coded PHY is conditional on support for both Coded PHY and extended advertising.
- Public MQTT brokers are shared test services; TLS does not provide broker-side privacy or ACL.
- MQTT payload is end-to-end AES-GCM protected; topic obfuscation is not authorization.
- Public channels have no confidentiality; closed-channel passwords must be high entropy.
- No app-owned backend, registration, phone numbers, or SMS.
- All network, GATT, codec and audio queues are bounded; Android main thread must not block.
- Start microphone FGS only from a visible user PTT action with RECORD_AUDIO granted.
- Hardware-specific behavior cannot be fully validated by hosted CI; tests cover policy and protocol logic.

## Review Focus
- Malformed, truncated or oversized transport frames — reject before large allocation.
- Duplicate packets arriving over separate transports — assert single delivery and no relay loop.
- TTL values 0 and 1 — local delivery and no further forwarding.
- Wrong channel password or tampered AEAD payload — decryption must fail.
- ADPCM edge samples and odd sample counts — preserve sample count and bounded error.
- Battery transitions and reconnect storms — bridge stops and backoff remains bounded.
- Speaker changes and out-of-order frames — no unbounded jitter queue or concurrent speaker playback.

---

### Task 1: Mesh routing and channel cryptography
**Files:** Create MeshRouter.kt, ChannelKeyDerivation.kt, NodeIdentityStore.kt; modify MeshPacket.kt; tests MeshRouterTest.kt and ChannelKeyDerivationTest.kt.
**Interfaces:** MeshRouter accepts MeshPacket + ingress transport and returns bounded outbound routing decisions. ChannelKeyDerivation derives AES-256 SecretKey and HMAC-based opaque topic ID. NodeIdentityStore returns persistent 16-character lowercase hex ID from 8 random bytes and encrypts private profile values with Android Keystore AES-GCM.
- [ ] Write tests for duplicate packet across ingress paths, TTL boundary, deterministic topic ID, wrong passphrase and stable identity.
- [ ] Trigger test-only CI commit and confirm expected failures.
- [ ] Implement router, topic derivation and identity store.
- [ ] Run full unit tests via CI.

### Task 2: Transport contract and MQTT bridge
**Files:** Create MeshTransport.kt, InternetMqttTransport.kt, PublicBrokerPool.kt and MqttTopicResolverTest.kt; modify app/build.gradle.kts.
**Interfaces:** MeshTransport exposes id, StateFlow state, incoming Flow<ByteArray>, start/stop/send. MQTT uses Paho async API over ssl://host:8883, automatic reconnect and bounded retry delay; never disable certificate validation. It forwards encoded MeshPacket bytes without interpreting user payload.
- [ ] Write topic and broker failover tests.
- [ ] Trigger CI and inspect expected failures.
- [ ] Add Paho dependency and implement TLS connection, subscriptions, publish, reconnect/failover.
- [ ] Run tests and CI build/lint.

### Task 3: BLE Long Range transport
**Files:** Create BleCapabilities.kt, BleScanPolicy.kt, BleMeshTransport.kt and BleScanPolicyTest.kt; modify AndroidManifest.xml.
**Interfaces:** Capability snapshot keeps Coded PHY, extended advertising, actual PHY and legacy fallback separate. Turbo requests non-legacy LE_CODED primary/secondary PHY and TX power HIGH only if capabilities permit. All scans use SERVICE_UUID filter; GATT queue is serialized.
- [ ] Write policy tests for capability combinations, foreground/background and low battery.
- [ ] Trigger CI to confirm RED.
- [ ] Implement advertiser/scanner, capability callbacks, GATT discovery and bounded serialized transfer.
- [ ] Run tests, lint and build.

### Task 4: Wi-Fi Direct transport
**Files:** Create WifiDirectTransport.kt and SocketFrameCodec.kt; test SocketFrameCodecTest.kt.
**Interfaces:** SocketFrameCodec uses a 4-byte length prefix and maximum encoded Mesh frame. Group owner hosts TCP ServerSocket; peer connects to group-owner address. IO runs on Dispatchers.IO and is cancelled on P2P disconnect.
- [ ] Test length limits, truncation and frame round-trip.
- [ ] Confirm tests fail before implementation.
- [ ] Implement WifiP2pManager lifecycle and socket client/server.
- [ ] Run CI.

### Task 5: Hybrid manager, routing integration and power policy
**Files:** Create HybridTransportManager.kt, NetworkMode.kt, BatteryPowerPolicy.kt; modify MeshForegroundService.kt; test HybridTransportManagerTest.kt and BatteryPowerPolicyTest.kt.
**Interfaces:** Manager owns transports, consumes incoming bytes, decodes MeshPacket and delegates to MeshRouter. ONLINE_HYBRID requires live MQTT connection and active local Mesh. Bridge defaults true; battery <=15% or ACTION_BATTERY_LOW disables MQTT relay; user preference can disable it. Notification shows peer count, online/offline and power mode.
- [ ] Test bridge routing, duplicate packet across MQTT/BLE, network state and battery boundary.
- [ ] Confirm RED in CI.
- [ ] Implement manager, ConnectivityManager callback and power/service integration.
- [ ] Run all tests and build.

### Task 6: IMA ADPCM and voice frame protocol
**Files:** Create VoiceCodec.kt and VoiceFrame.kt; test VoiceCodecTest.kt and VoiceFrameTest.kt; modify MeshPacket.kt.
- [ ] Test sample count, compression ratio, bounded reconstruction error, odd sample counts and malformed frames.
- [ ] Trigger CI and confirm RED.
- [ ] Implement IMA ADPCM encoder/decoder and strict voice frame codec.
- [ ] Run tests.

### Task 7: PTT recorder, player, speaker queue and Roger Beep
**Files:** Create PttAudioRecorder.kt, PttAudioPlayer.kt, SpeakerQueue.kt and RogerBeep.kt; test SpeakerQueueTest.kt; modify AndroidManifest.xml.
- [ ] Test bounded speaker queue, deterministic release and duplicate speaker frames.
- [ ] Confirm RED in CI.
- [ ] Implement AudioRecord VOICE_COMMUNICATION, optional NS/AEC, RMS StateFlow, AudioTrack jitter buffer, Roger beep and haptics.
- [ ] Run CI; hardware capture/playback remains a device-test requirement.

### Task 8: Dependency injection, docs and final verification
**Files:** Create Hilt modules for transport, crypto, identity and audio; modify AndroidManifest.xml, .github/workflows/android.yml, ARCHITECTURE.md and README.md.
- [ ] Register dependencies and update stage 3–4 architecture/status docs.
- [ ] Expand CI branch and PR triggers to include this feature branch and PRs targeting stage 2.
- [ ] Run unit tests, lintDebug, assembleDebug and assembleRelease.
- [ ] Review diff and retain draft PR; do not merge to main without explicit permission.

## Final verification
- GitHub Actions success for unit tests, lint, debug APK and release APK.
- Confirm artifact contains both APK variants.
- Review diff for TODO placeholders, disabled TLS validation, unbounded queues, network calls on main thread and microphone FGS without user-triggered permission.
- Hardware testing on at least two Android phones remains required for BLE Coded PHY, Wi-Fi Direct and audio routing.
