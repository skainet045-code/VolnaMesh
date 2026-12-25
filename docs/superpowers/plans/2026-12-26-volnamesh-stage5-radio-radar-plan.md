# Stage 5 — Radio, Radar and SOS Compass Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Deliver Stage-A Android UI for the PTT radio and Radar/SOS compass, connected to the existing Mesh transport and audio services.

**Architecture:** Keep transport/audio orchestration in the existing domain/data layer. Add narrow Android presentation ViewModels, a sensor adapter, a validated SOS packet codec, and Compose screens that observe real StateFlows. Build only the two Stage-A destinations; Chats and Profile remain for Step B.

**Tech Stack:** Kotlin 2.2.21, JDK 17, Android SDK 35, minSdk 26, Compose BOM 2025.10.00, Material 3, Coroutines/StateFlow, Hilt, Android SensorManager and LocationManager.

**Spec:** User-provided VolnaMesh Stage-A mega-prompt, 2026-12-26.

## Global Constraints
- Preserve the existing stage-3-4-hybrid-transport-ptt backend and build Stage 5 on top of it.
- Android SDK 35, minSdk 26, Java 17, Kotlin 2.2.21, AGP 8.13.2, Hilt 2.57.2.
- OLED background #0A0C10; surface #131720; border #232A38; orange #FF5500; emerald #00E676; cyan #00D2FF; crimson #FF1744.
- Never fabricate nearby nodes, callsigns, RSSI, hop count, or RF frequency. Radar uses parsed BLE identities and RSSI; unknown callsigns use a short node ID.
- A phone's BLE/Wi-Fi Mesh link is not a PMR446 radio: channel labels must not imply that Android transmits on 446 MHz.
- Mark RSSI distance as a rough estimate, not a ranging measurement. Directly observed neighbors are one hop; unknown multi-hop paths are not displayed as facts.
- SOS packets use the existing AES-GCM envelope. Channel 01 uses a deliberately public shared key and therefore does not provide location confidentiality; closed channels require a shared passphrase.
- Request microphone/location permissions only when users invoke the relevant feature. Handle absent sensors/GPS and permission denial without crashing.
- No MockData, inert buttons, TODOs, or simulated backend state.
- Step B (Chats, Room, Profile, APK sharing, QR server, release ProGuard and RuStore engineering) is out of scope.

## Review Focus
- BLE advertisements without a valid 8-byte node identity must never become radar nodes — parser test.
- Malformed, truncated, or out-of-range SOS payloads must be rejected — SOS codec test.
- Heading across north (359°/1°) must wrap to the shortest signed angular difference — compass math test.
- Missing location, unavailable sensors, or denied permissions must produce an explicit unavailable state — ViewModel policy tests and CI compile/lint.
- Releasing PTT during recorder startup must not leave the microphone or transport PTT state active — serialized capture lifecycle and CI tests.

---

### Task 1: SOS payload and compass math contracts
**Files**
- Create: app/src/main/java/com/volnamesh/app/domain/sos/SosPayload.kt
- Create: app/src/main/java/com/volnamesh/app/domain/sos/SosPayloadCodec.kt
- Create: app/src/main/java/com/volnamesh/app/domain/sos/CompassMath.kt
- Test: app/src/test/java/com/volnamesh/app/domain/sos/SosPayloadCodecTest.kt
- Test: app/src/test/java/com/volnamesh/app/domain/sos/CompassMathTest.kt

**Interfaces**
- SosPayloadCodec.encode(payload: SosPayload): ByteArray; decode(bytes: ByteArray): SosPayload.
- CompassMath.relativeHeading(deviceAzimuthDegrees: Float, targetBearingDegrees: Float): Float.
- SOS codec uses a versioned binary format, bounded callsign bytes, finite coordinates, non-negative timestamp, strict length checks, and no trailing data.

- [ ] Add failing round-trip, malformed-input, bounds, and heading-wrap tests.
- [ ] Run tests through GitHub Actions and confirm they fail because contracts are absent.
- [ ] Implement the codec and angle math required by those tests.
- [ ] Re-run unit tests and confirm they pass.

### Task 2: Real BLE radar observations
**Files**
- Modify: app/src/main/java/com/volnamesh/app/data/transport/ble/BleMeshTransport.kt
- Create: app/src/main/java/com/volnamesh/app/data/transport/ble/BleDiscoveredPeer.kt

**Interfaces**
- Expose a read-only StateFlow of peers containing parsed 8-byte node ID, RSSI, last-seen elapsed time, and SOS beacon bit.
- Drop malformed/short service data and the local node. Expire stale observations and do not expose device MAC addresses to presentation code.

- [ ] Add a parser test for valid, malformed, and own-node advertisements.
- [ ] Verify the parser test fails before implementation.
- [ ] Parse only valid beacon data in the BLE scan callback and publish bounded peer snapshots.
- [ ] Run BLE and full unit test suites.

### Task 3: Compass sensors and location lifecycle
**Files**
- Create: app/src/main/java/com/volnamesh/app/util/CompassSensorManager.kt
- Create: app/src/main/java/com/volnamesh/app/util/DeviceLocationSource.kt

**Interfaces**
- Compass adapter publishes magnetic azimuth StateFlow using accelerometer + magnetic field sensors, remapped for display rotation.
- Location source publishes GPS Location updates only while explicitly started and permission is granted; stop unregisters listeners.
- No synthetic heading or GPS fallback.

- [ ] Add unit tests to pure compass math and location-permission policy.
- [ ] Implement lifecycle-safe Android sensor/location adapters.
- [ ] Verify API 26+ compatibility through compile/lint.

### Task 4: Presentation ViewModels and DI wiring
**Files**
- Create: app/src/main/java/com/volnamesh/app/presentation/ptt/PttViewModel.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/radar/RadarViewModel.kt
- Modify: app/src/main/java/com/volnamesh/app/di/MeshModule.kt

**Interfaces**
- PTT state observes recorder level/dB, recording mode, player speaker/busy state, network mode, nearby peer count, bridge preference/effective state, radio capability and actual PHY.
- PTT commands select channel, configure a closed-channel password through the existing Keystore-backed store, switch BLE radio mode, toggle bridge, and serialize press/release capture calls.
- Radar state observes real BLE peers and incoming encrypted SOS packets. It computes a compass pointer only when current GPS, SOS GPS, and sensor heading are all available.
- SOS send creates a real encrypted broadcast MeshPacket and routes it through HybridTransportManager.

- [ ] Add tests for SOS payload interpretation and missing sensor/location states.
- [ ] Implement ViewModels using existing singleton backend objects.
- [ ] Register sensor and location adapters in Hilt.
- [ ] Run all unit tests and check dependency injection through debug compilation.

### Task 5: Tactical Compose theme and reusable components
**Files**
- Modify: app/src/main/java/com/volnamesh/app/presentation/theme/Color.kt
- Modify: app/src/main/java/com/volnamesh/app/presentation/theme/Theme.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/components/LiveStatusHeader.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/components/NavigationCapsule.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/components/SignalWaveform.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/components/TacticalCard.kt

- [ ] Implement the explicit OLED palette and Material 3 scheme.
- [ ] Add reusable status, tactile navigation, waveform and glass/carbon surfaces with spring feedback.
- [ ] Check contrast, font scaling, touch targets and dark-only color usage in lint/build.

### Task 6: Radio and Radar/SOS Compose screens
**Files**
- Create: app/src/main/java/com/volnamesh/app/presentation/ptt/RadioScreen.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/radar/RadarScreen.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/radar/SosSlider.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/radar/RadarCanvas.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/radar/OfflineCompass.kt

- [ ] Build channel selector, password dialog, live audio canvas, hold-to-talk surface and bridge/range switches.
- [ ] Build radar canvas from real BLE peer StateFlow, SOS swipe control and sensor/GPS compass.
- [ ] Verify every interactive control calls a ViewModel or system permission/settings callback.

### Task 7: Stage-A navigation and app entry integration
**Files**
- Modify: app/src/main/java/com/volnamesh/app/MainActivity.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/navigation/StageAAppShell.kt
- Modify: app/src/main/java/com/volnamesh/app/presentation/onboarding/PermissionOnboardingScreen.kt

- [ ] Preserve onboarding and connect its service action to the two implemented Stage-A destinations.
- [ ] Add persistent LiveStatusHeader and two-tab navigation capsule; leave Step-B destinations out until their real implementations exist.
- [ ] Run testDebugUnitTest, lintDebug, assembleDebug and assembleRelease in GitHub Actions.
- [ ] Review the final diff and open a draft PR targeting the Stage 3–4 integration branch, not main.
