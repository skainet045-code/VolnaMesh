# «Пользовательский пакет» Implementation Plan

> REQUIRED SUB-SKILL: superpowers:executing-plans. Steps use checkbox syntax for tracking.

**Goal:** Add hardware PTT, screen-off audio, selectable audio routing, survival power profiles, OEM battery guidance, and RuStore release materials.

**Architecture:** Keep the existing PTT recorder/player and transport stack. Normalize hardware media/volume events into a shared flow, let the foreground service own hardware-triggered capture, inject an AudioRouteManager and PowerProfileStore, and document signing/listing in the repository.

**Tech Stack:** Kotlin/JDK 17, Android SDK 35/minSdk 26, Android MediaSession, AudioManager/AudioDeviceInfo, PowerManager, Jetpack Compose Material 3, Hilt, Coroutines/StateFlow, GitHub Actions.

**Spec:** docs/superpowers/specs/2026-12-26-volnamesh-million-user-pack-design.md

## Global Constraints
- Keep minSdk 26, compile/target SDK 35, JDK 17.
- Do not replace MeshPacket, HybridTransportManager, PttAudioRecorder, or PttAudioPlayer protocol.
- Volume keys are intercepted only while MainActivity is foreground; MediaSession handles supported headset key events through the service.
- Hardware PTT defaults to enabled; microphone permission is always required before capture.
- Screen-off capture requires microphone FGS to have been started while UI is eligible/foreground; do not claim a background-start bypass.
- Survival auto-threshold is strictly below 20% or system battery-low; manual Survival also applies.
- PARTIAL_WAKE_LOCK is acquired only while capture/playback is active and is released on idle, error, timeout, stop, and service destruction.
- Never commit signing keys/passwords; signed release is conditional on local or CI signing configuration.

## Review Focus
- Volume ACTION_DOWN repeat and mismatched ACTION_UP must not strand PTT or generate duplicate starts.
- Headset ACTION_DOWN/ACTION_UP and service restart must not leave the recorder running.
- No available headset / disconnected Bluetooth route must fall back to built-in speaker without crashing.
- Auto Survival must not permanently overwrite the user's selected profile or manual MQTT preference.
- OEM autostart intents can be absent or blocked by SecurityException; UI must retain a working standard settings fallback.

---

### Task 1: Pure PTT input and power policy
Files: create domain/audio/HardwarePttKeyPolicy.kt and core/power/PowerProfile.kt; add unit tests.
Interfaces: HardwarePttKeyPolicy.onKey(key, action, repeatCount): PttKeyAction?; PowerProfilePolicy.resolve(selected, batteryPercent, systemLow); PowerProfilePolicy.shouldScanLowLatency(profile, screenInteractive, pttActive).
- [ ] Write tests for first down, repeat down, matching up, mismatched up, new down after release, and duplicate start suppression.
- [ ] Verify RED via CI test job.
- [ ] Implement pure policy classes.
- [ ] Verify GREEN via CI unit tests.

### Task 2: Shared settings and hardware PTT service path
Files: create HardwarePttController.kt, PttViewModel.kt, PowerProfileStore.kt, SelectedChannelStore.kt; modify MainActivity.kt, RadioViewModel.kt, MeshForegroundService.kt, MeshModule.kt, PttAudioRecorder.kt, AndroidManifest.xml.
- [ ] Write tests for volume PTT default enabled and persistent user-off selection.
- [ ] Verify RED via CI.
- [ ] Implement SharedFlow controller, selected channel synchronization, service event collector, platform MediaSession callback, and matching teardown.
- [ ] Keep microphone FGS active while hardware PTT remains enabled after the user granted RECORD_AUDIO; otherwise use normal connected-device type only.
- [ ] Route hardware stop through the existing recorder.stop() so Roger Beep/vibration remain intact.
- [ ] Verify GREEN with CI.

### Task 3: AudioRouteManager and wake lock
Files: create AudioRouteManager.kt; add pure route-selection tests; modify MeshModule.kt, MeshForegroundService.kt, PttAudioPlayer.kt, RadioViewModel.kt, RadioScreen.kt.
Interfaces: AudioRoutePreference = AUTO | SPEAKER | HEADSET; AudioRouteManager.start()/stop()/setPreference(), StateFlow<AudioRouteState>. AUTO chooses Bluetooth headset/BT SCO/wired headset before built-in speaker.
- [ ] Write pure route-priority tests and verify RED.
- [ ] Implement API 31+ setCommunicationDevice; legacy Bluetooth SCO/speaker fallback for API 26–30.
- [ ] Start/stop callback registration with the foreground service lifecycle.
- [ ] Feed output preference/status into RadioScreen.
- [ ] Combine recorder/player state in MeshForegroundService; acquire bounded PARTIAL_WAKE_LOCK only while active.
- [ ] Verify GREEN with CI; physical route tests remain required.

### Task 4: Survival power saver
Files: modify BatteryPowerPolicy.kt, BleScanPolicy.kt, BleMeshTransport.kt, MeshTransport.kt, HybridTransportManager.kt, MeshModule.kt, RadioViewModel.kt, VolnaMainHost.kt, ProfileScreen.kt.
- [ ] Add tests for manual Survival, auto Survival below 20%, exact 20% boundary, system-low, and selected-profile restoration.
- [ ] Verify RED.
- [ ] Implement profile store and effective-profile StateFlow.
- [ ] Turbo enables BLE TURBO, low-latency scan override, and requested Internet bridge.
- [ ] Balanced uses current screen/PTT/battery adaptive policy.
- [ ] Survival sets BLE ECO + ECONOMY scan, forces effective MQTT off, and blocks outgoing PTT while preserving incoming playback/SOS.
- [ ] Add quick profile control and settings/profile selection.
- [ ] Verify GREEN.

### Task 5: BatteryOptimizationHelper
Files: create BatteryOptimizationHelper.kt; modify AndroidManifest.xml, MainActivity.kt, ProfileScreen.kt.
- [ ] Write tests for manufacturer normalization and supported OEM hint selection.
- [ ] Verify RED.
- [ ] Implement isIgnoringBatteryOptimizations and explicit ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS launch with fallback.
- [ ] Best-effort Xiaomi/Redmi/POCO and Honor/Huawei autostart activities; handle ActivityNotFoundException/SecurityException and keep manual instructions.
- [ ] Samsung receives One UI battery/background guidance and standard settings fallback.
- [ ] Verify GREEN.

### Task 6: RuStore signing and listing
Files: create docs/rustore-listing.md, keystore.properties.example; modify app/build.gradle.kts, .gitignore, README.md.
- [ ] Check title/short/full description lengths against RuStore's current limits.
- [ ] Add conditional Gradle signing config backed by local keystore properties or CI environment variables.
- [ ] Ensure secrets and private keystore files are ignored by git.
- [ ] Document signed APK/AAB build and RuStore's separate AAB signature upload.
- [ ] Verify release Gradle configuration in CI without exposing a signing key.

### Task 7: Final review and handoff
- [ ] Run GitHub Actions for the complete feature branch: unit tests, lint, assembleDebug, assembleRelease.
- [ ] Review exact file diff and CI logs.
- [ ] Keep PR Draft and unmerged pending physical device validation.
- [ ] Record unsupported hardware/OEM behaviors as explicit limitations.