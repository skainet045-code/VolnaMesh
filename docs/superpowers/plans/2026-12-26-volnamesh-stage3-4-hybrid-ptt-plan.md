# Stage 3+4 Hybrid Transport and PTT Implementation Plan

> **For agentic workers:** Implement the plan task-by-task and review each task before moving on. Steps use checkbox syntax; each completed task must have its own CI verification checkpoint.

**Goal:** Build BLE GATT, Wi-Fi Direct, Bluetooth Classic RFCOMM fallback, and optional MQTT transport adapters around one MeshRouter, then provide encrypted low-bitrate Push-to-Talk audio.

**Architecture:** Domain owns transport contracts, packet routing, key derivation contracts, and pure audio codec logic. Android data adapters own Bluetooth, Wi-Fi Direct, MQTT, Keystore persistence, AudioRecord, and AudioTrack. HybridTransportManager coordinates transport lifecycle, power policy, and bridge forwarding without duplicating deduplication.

**Tech Stack:** Kotlin, Coroutines/Flow/StateFlow, Android SDK 35 (minSdk 26), Java 17, Hilt 2.57.2, Android Bluetooth LE/GATT + Classic RFCOMM, WifiP2pManager, Eclipse Paho MQTT v3.1.1 1.2.5, Android Keystore AES-GCM, IMA ADPCM.

**Spec:** `docs/superpowers/specs/2026-12-26-volnamesh-stage3-4-hybrid-ptt-design.md`

## Global Constraints

- Keep `compileSdk=35`, `targetSdk=35`, `minSdk=26`, JDK 17, Gradle 8.13, AGP 8.13.2, Kotlin 2.2.21, and Hilt 2.57.2.
- Preserve all existing MeshPacket wire values 1–5; append PTT_AUDIO=6 and VOICE_NOTE=7 only.
- Reuse MeshPacketCodec, PacketFragmenter, PacketReassembler, MeshPayloadCipher, MeshPacketEncryption, and PacketDeduplicator.
- No self-hosted server, account, SMS, plaintext channel passwords, trust-all TLS, external native codec dependency, or UI for Stage 5.
- MQTT bridge defaults on as requested, but battery-low mode disables it; the user can turn it off.
- MQTT public-broker delivery is best-effort and must never be treated as guaranteed SOS delivery.
- Keep Android foreground-service microphone activation tied to explicit user-initiated PTT and granted RECORD_AUDIO.
- CI must run unit tests, lint, debug APK, and release APK. Hardware radio interop must be documented separately from CI evidence.

## Review Focus

- Unsupported Coded PHY / Extended Advertising / AdvertisingSet API: test fallback to legacy advertising and preserve discovery.
- Fragment corruption, MTU changes, duplicate callbacks, and reconnects: test bounded reassembly and serialized GATT writes.
- MQTT reconnect/failover and packets returning through another transport: test deduplication, TTL, and no bridge loops.
- Weak passwords, changed channel salt, invalid MQTT envelope, and expired AES-GCM tag: test KDF separation and fail-closed decrypt.
- Screen-off, battery-low, missing runtime permission, and background PTT start: test low-power policy and service refusal rather than silent operation.
- Audio truncation, odd sample count, silence, clipping, and malformed ADPCM header: test exact decoded sample length and bounded player queue.

---

### Task 1: Protocol compatibility and centralized MeshRouter

**Files:**
- Modify: `app/src/main/java/com/volnamesh/app/domain/mesh/MeshPacket.kt`
- Create: `app/src/main/java/com/volnamesh/app/domain/mesh/MeshRouter.kt`
- Create: `app/src/main/java/com/volnamesh/app/domain/mesh/transport/TransportId.kt`
- Test: `app/src/test/java/com/volnamesh/app/domain/mesh/MeshRouterTest.kt`

**Interfaces:**
- Consumes: `MeshPacket`, `PacketDeduplicator`, `MeshPacket.forwarded()`.
- Produces: `MeshRouter.accept(packet, sourceTransport): RouteDecision`; decision distinguishes duplicate, locally delivered, and relayed packet. Relay never returns to the source transport.

- [ ] Add failing tests for legacy wire values, new payload values, duplicate arrival from different transports, broadcast delivery, and TTL stopping.
- [ ] Add `PTT_AUDIO(6)` and `VOICE_NOTE(7)` without changing values 1–5.
- [ ] Implement MeshRouter using one PacketDeduplicator and explicit source-exclusion routing.
- [ ] Run protocol and router tests.

### Task 2: Channel key derivation, MQTT envelope, and device identity

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/core/crypto/ChannelKeyDeriver.kt`
- Create: `app/src/main/java/com/volnamesh/app/core/crypto/MqttPacketEnvelope.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/identity/EncryptedProfileStore.kt`
- Test: `app/src/test/java/com/volnamesh/app/core/crypto/ChannelKeyDeriverTest.kt`
- Test: `app/src/test/java/com/volnamesh/app/core/crypto/MqttPacketEnvelopeTest.kt`

**Interfaces:**
- Consumes: `MeshPacketCodec`, `MeshPayloadCipher`, Android Keystore.
- Produces: `ChannelKeyDeriver.derive(password: CharArray, salt: ByteArray, channelName: String): ChannelKeyMaterial`; `topicFor(material): String`; `MqttPacketEnvelope.seal/open`; encrypted stable 8-byte node identity and callsign persistence.
- Topic derivation uses PBKDF2-HMAC-SHA256 with a per-channel 16-byte salt and separated HMAC/AES keys. MQTT envelope encrypts the complete encoded MeshPacket, not only its payload.

- [ ] Write tests for deterministic derivation, salt separation, channel-name separation, wrong-password rejection, envelope tampering, and exact packet round-trip.
- [ ] Implement PBKDF2/HMAC key separation, opaque topic generation, and authenticated envelope encoding.
- [ ] Implement a Keystore-backed encrypted profile blob; never persist plaintext password outside encrypted storage.
- [ ] Run crypto tests and lint.

### Task 3: Transport contracts and BLE framing

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/domain/mesh/transport/MeshTransport.kt`
- Create: `app/src/main/java/com/volnamesh/app/domain/mesh/transport/TransportStatus.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/ble/BleFragmentCodec.kt`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/ble/BleFragmentCodecTest.kt`

**Interfaces:**
- Produces: `MeshTransport.incoming: Flow<TransportPacket>`, `start/stop/send`; transport packet includes `MeshPacket` and source transport id.
- BLE fragment frame carries transfer id, fragment index/count, total byte length, CRC32, and bounded payload.

- [ ] Add tests for BLE fragment encode/decode, malformed indices/counts, CRC mismatch, and length overflow.
- [ ] Implement transport-neutral contract and bounded BLE framing.

### Task 4: BLE discovery, Long Range, GATT server/client, and queues

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/data/transport/ble/BleMeshTransport.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/ble/BlePowerProfile.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/ble/BlePowerProfileTest.kt`

**Interfaces:**
- Consumes: MeshTransport, MeshPacketCodec, existing PacketFragmenter/PacketReassembler, BLE framing.
- Produces: BLE start/stop, peer count StateFlow, low-latency/balanced/eco profile changes, GATT writes through per-peer serialized queues.

- [ ] Test mode selection, unsupported features, and battery-low behavior.
- [ ] Implement service-UUID ScanFilter scanning and legacy advertising.
- [ ] Implement separately gated AdvertisingSet/Coded PHY path and legacy fallback.
- [ ] Implement GATT server characteristic and GATT client connection lifecycle; request MTU and serialize writes per peer.
- [ ] Reassemble incoming frames under strict transfer/count/size bounds and emit decoded packets.
- [ ] Handle permission revocation, Bluetooth off, GATT timeout, disconnect, and callback races without crashing the service.
- [ ] Run unit tests, lint, and CI compile.

### Task 5: Wi-Fi Direct socket transport

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/data/transport/wifidirect/WifiDirectTransport.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/wifidirect/SocketPacketConnection.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/classic/BluetoothClassicTransport.kt`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/classic/RfcommFrameCodecTest.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/wifidirect/SocketFrameCodecTest.kt`

**Interfaces:**
- Consumes: MeshTransport and MeshPacketCodec.
- Produces: P2P discovery/connect/group lifecycle plus length-prefixed socket packet streams, with bounded frames, one reader per socket, and serialized writes.

- [ ] Add tests for socket frame length prefix, EOF/truncation, oversized packet, and multiple consecutive frames.
- [ ] Implement WifiP2pManager channel, permission-aware discovery, connection callbacks, and group-owner/client socket roles.
- [ ] Implement bounded socket read/write jobs and clean shutdown on group loss.
- [ ] Document that actual P2P negotiation requires two supported physical devices.

### Task 6: MQTT TLS transport and topic-based bridge

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/data/transport/mqtt/InternetMqttTransport.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/mqtt/MqttBrokerPool.kt`
- Modify: `app/build.gradle.kts`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/mqtt/MqttBrokerPoolTest.kt`

**Interfaces:**
- Consumes: MeshTransport, ChannelKeyDeriver, MqttPacketEnvelope.
- Produces: TLS MQTT client with anonymous client id, bounded broker failover/backoff, reconnect/resubscribe, topic subscribe/publish, and connection StateFlow.
- No trust-all certificate or hostname verifier override. MQTT broker connectivity, not raw network availability, defines MQTT-online state.

- [ ] Add tests for broker ordering/backoff, topic validation, and envelope publish/receive path.
- [ ] Add the stable Eclipse Paho MQTT v3.1.1 dependency.
- [ ] Implement MqttAsyncClient callbacks, TLS options, public broker pool, reconnect and clean close.
- [ ] Verify MQTT unavailable/offline state does not interrupt BLE/Wi-Fi operation.

### Task 7: Hybrid manager, bridge policy, power policy, and FGS integration

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/data/transport/HybridTransportManager.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/ConnectivityMonitor.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/transport/PowerPolicyMonitor.kt`
- Modify: `app/src/main/java/com/volnamesh/app/service/MeshForegroundService.kt`
- Create: `app/src/main/java/com/volnamesh/app/di/MeshTransportModule.kt`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/BridgePolicyTest.kt`

**Interfaces:**
- Consumes: all MeshTransport implementations, MeshRouter, connectivity and battery policy.
- Produces: `StateFlow<HybridNetworkState>` with ONLINE_HYBRID/OFFLINE_MESH, bridge toggle state, peer count, adaptive BLE mode, and service notification text.
- Bridge must route by packetId via the one MeshRouter, never duplicate packets, and never republish to the incoming source.

- [ ] Add tests for bridge on/off, duplicate MQTT↔BLE packet, TTL stop, network state, screen profile, and battery-low gateway cutoff.
- [ ] Implement ConnectivityManager.NetworkCallback and dynamic screen/battery monitor.
- [ ] Integrate transports and router with Hilt.
- [ ] Update notification with peer count and online/offline mode.
- [ ] Ensure microphone FGS type is only started from the visible PTT action with RECORD_AUDIO already granted.

### Task 8: Pure Kotlin IMA ADPCM codec

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/domain/audio/VoiceCodec.kt`
- Create: `app/src/main/java/com/volnamesh/app/domain/audio/VoiceFrame.kt`
- Test: `app/src/test/java/com/volnamesh/app/domain/audio/VoiceCodecTest.kt`

**Interfaces:**
- Produces: encode/decode for mono PCM16 at 8 kHz, 4-bit IMA ADPCM, explicit sample count and bounded frame metadata.
- Encoded 200 ms at 8 kHz is approximately 800 bytes before frame headers.

- [ ] Add failing tests for silence, waveform, min/max samples, odd sample counts, truncation, malformed headers, and exact decoded sample count.
- [ ] Implement IMA ADPCM nibble packing and decoding with explicit predictor/index state.
- [ ] Measure error bounds and encoded-size ratio in JVM tests.

### Task 9: PTT recorder, player, speaker queue, Roger Beep, and vibration

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/data/audio/PttAudioRecorder.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/audio/PttAudioPlayer.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/audio/PttAudioEngine.kt`
- Create: `app/src/main/java/com/volnamesh/app/data/audio/RogerBeepGenerator.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: `app/src/test/java/com/volnamesh/app/domain/audio/SpeakerQueueTest.kt`
- Test: `app/src/test/java/com/volnamesh/app/domain/audio/RogerBeepGeneratorTest.kt`

**Interfaces:**
- Recorder captures AudioRecord PCM, applies supported NoiseSuppressor/AcousticEchoCanceler, emits encoded packet frames and `StateFlow<Float>` RMS.
- Player decodes packets, serializes speakers in a bounded queue, uses AudioTrack with 1–2-frame jitter buffer, and stops deterministically.
- Engine coordinates permission-aware user PTT start/stop and submits packets to HybridTransportManager.

- [ ] Test speaker queue ordering/capacity and synthesized Roger beep duration/amplitude.
- [ ] Implement AudioRecord lifecycle, actual sample rate negotiation, effects lifecycle, RMS and frame packaging.
- [ ] Implement AudioTrack streaming, bounded jitter buffer, non-overlapping speakers, interruption and audio focus handling.
- [ ] Implement Roger Beep synthesis and VibratorManager/fallback.
- [ ] Update service lifecycle to start/stop microphone foreground type only for active user PTT.

### Task 10: Documentation, CI, and integration verification

**Files:**
- Modify: `README.md`
- Modify: `ARCHITECTURE.md`
- Modify: `.github/workflows/android.yml`

- [ ] Update documentation with transport topology, public MQTT broker caveats, privacy boundaries, FGS rules, and device test matrix.
- [ ] Ensure CI triggers on `stage-3-4-hybrid-ptt` and pull requests targeting its base branch.
- [ ] Run GitHub Actions: unit tests, lint, debug APK, release APK.
- [ ] Fix all failures and rerun CI until green.
- [ ] Request a code review and verify the final PR diff.
- [ ] Report CI evidence separately from physical-device interoperability; do not mark radio range or multi-device transport tested without real-device evidence.
