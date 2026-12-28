# VolnaMesh Internet Bridge Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Finish the existing anonymous MQTT bridge with persistent identity/settings, private DM routing, resilient failover and source-aware chat delivery without replacing the existing network stack.

**Architecture:** Reuse the current Paho async transport, MeshRouter replay protection, MeshSystemMonitor, and MeshForegroundService. Add a small Preferences DataStore settings/identity repository and carry ingress metadata alongside the existing packet flow for ChatViewModel.

**Tech Stack:** Kotlin, Coroutines/StateFlow, Eclipse Paho MQTT v3, AndroidX Preferences DataStore 1.3.0, Android ConnectivityManager, JUnit 4, Jetpack Compose.

**Spec:** `docs/superpowers/specs/2026-12-26-volnamesh-internet-bridge-hardening-design.md`

## Global Constraints

- Never write directly to `main`; update only `release/v1.0.0`.
- No registration, phone numbers, emails, SMS, or proprietary backend.
- Reuse the existing Paho transport and encrypted MeshPacket pipeline.
- TLS/8883 is default; TCP/1883 is opt-in and disabled by default.
- Preserve AES-GCM payload encryption and HMAC-SHA256 closed-channel topics.
- Keep `MeshForegroundService` as the owner of the running transport manager.
- Do not claim physical radio/audio validation from hosted CI.

## Review Focus

- DataStore contains a malformed/old sender ID or client ID; validate and regenerate safely.
- Duplicate packets arriving over BLE and MQTT; one copy only reaches local delivery/relay.
- MQTT disconnect storms; reconnect delay grows exponentially and is reset only after a stable session.
- A private DM is published to the recipient topic and the local node subscribes only to its own DM topic.
- Network handover temporarily removes validated Internet; the bridge stops without disabling BLE/Wi-Fi Mesh.
- TTL 0 packets are delivered locally but never relayed; TTL 1 packets can be relayed once with TTL 0.

---

### Task 1: Durable anonymous identity and gateway preference

**Files:**
- Create: `app/src/main/java/com/volnamesh/app/core/settings/MeshSettingsStore.kt`
- Modify: `app/build.gradle.kts`, `app/src/main/java/com/volnamesh/app/di/MeshModule.kt`, `app/src/main/java/com/volnamesh/app/domain/transport/HybridTransportManager.kt`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/mqtt/MqttIdentityTest.kt`

**Interfaces:**
- Produces `MeshSettingsStore.isInternetGatewayEnabled: Flow<Boolean>`
- Produces `MeshSettingsStore.setInternetGatewayEnabled(Boolean)`
- Produces `MeshSettingsStore.getOrCreateMqttIdentity(senderId: String): MqttIdentity`
- Produces `MqttIdentity(senderId: String, clientId: String)`

- [ ] Write JUnit tests for valid 16-hex sender IDs, invalid ID rejection, exact `volna_<UUID>` client ID format, and stable identity format.
- [ ] Run the focused test and confirm it fails because the identity implementation is absent.
- [ ] Add Preferences DataStore 1.3.0 and implement transactional creation/persistence.
- [ ] Inject the store into the manager; default bridge preference to true and persist user changes.
- [ ] Re-run focused tests and `:app:testDebugUnitTest`.

### Task 2: MQTT topic routing and resilient failover

**Files:**
- Modify: `app/src/main/java/com/volnamesh/app/data/transport/mqtt/InternetMqttTransport.kt`, `MqttTopicResolver.kt`, `PublicBrokerPool.kt`, `app/src/main/java/com/volnamesh/app/di/MeshModule.kt`
- Test: `app/src/test/java/com/volnamesh/app/data/transport/mqtt/MqttTopicResolverTest.kt`, `PublicBrokerPoolTest.kt`

**Interfaces:**
- `InternetMqttTransport(localNodeId: String, settingsStore: MeshSettingsStore, brokerPool: PublicBrokerPool)`
- `MqttTopicResolver.resolveDirectMessage(recipientId: String): String`
- Channel topics remain keyed by channel ID; direct packets use the recipient DM topic.
- The local node subscribes to configured channel topics plus its own DM topic.

- [ ] Add failing tests for deterministic SHA-256 DM topics, distinct recipients, and exact broker order.
- [ ] Run focused tests and confirm they fail before implementation.
- [ ] Load the stored client ID on start, remove the 23-character local restriction, and select MQTT 3.1.1 explicitly.
- [ ] Route broadcast packets to channel topics and direct packets to `volnamesh/v1/dm/<digest>`.
- [ ] Subscribe to the local DM topic; accept inbound packets only from configured channel topics or the local DM topic.
- [ ] Make reconnect backoff exponential on repeated short sessions; reset after a stable connection.
- [ ] Keep TCP/1883 available only through explicit configuration.
- [ ] Run focused MQTT tests and `:app:testDebugUnitTest`.

### Task 3: Network and Mesh routing semantics

**Files:**
- Modify: `app/src/main/java/com/volnamesh/app/core/power/MeshSystemMonitor.kt`, `app/src/main/java/com/volnamesh/app/domain/mesh/MeshPacket.kt`, `MeshRouter.kt`, `HybridTransportManager.kt`
- Create: `app/src/main/java/com/volnamesh/app/domain/transport/MeshPacketDelivery.kt`
- Test: `app/src/test/java/com/volnamesh/app/domain/mesh/MeshPacketTtlTest.kt`, `app/src/test/java/com/volnamesh/app/domain/transport/HybridTransportManagerTest.kt`

**Interfaces:**
- Adds `MeshPacketDelivery(packet: MeshPacket, ingress: MeshTransportId, hopCount: Int)`.
- Manager keeps `incomingPackets: SharedFlow<MeshPacket>` for existing consumers and adds `incomingPacketDeliveries: SharedFlow<MeshPacketDelivery>` for source-aware chat persistence.
- TTL 0 is not relayed; TTL 1 forwards once as TTL 0.

- [ ] Add failing TTL boundary tests and delivery-origin tests.
- [ ] Run focused tests and confirm expected failures.
- [ ] Fix NetworkCallback handling to rely on ordered onCapabilitiesChanged callbacks rather than synchronous capability reads in onAvailable.
- [ ] Implement the TTL 1 forwarding rule and emit delivery metadata from routeIncoming.
- [ ] Keep the existing atomic packet replay/deduplication behavior.
- [ ] Run focused tests and the whole unit-test task.

### Task 4: UI, service integration, docs and release verification

**Files:**
- Modify: `app/src/main/java/com/volnamesh/app/ui/screens/settings/ProfileViewModel.kt`, `ProfileScreen.kt`, `app/src/main/java/com/volnamesh/app/ui/navigation/VolnaMainHost.kt`, `app/src/main/java/com/volnamesh/app/ui/screens/chat/ChatViewModel.kt`, `app/build.gradle.kts`, `ARCHITECTURE.md`, `README.md`
- Existing integration retained: `MainActivity.kt`, `MeshForegroundService.kt`, `AndroidManifest.xml`.

**Interfaces:**
- Profile exposes the same gateway StateFlow and setter as the top app bar.
- Chat persists `Интернет` for MQTT ingress and `Mesh • N hops` for BLE/Wi-Fi ingress.
- No database migration is needed because `ChatMessageEntity.routeLabel` already exists.

- [ ] Add the Profile switch bound to the manager's persisted gateway StateFlow.
- [ ] Change chat collection to consume MeshPacketDelivery while keeping other packet consumers compatible.
- [ ] Persist source labels for incoming text and voice-note packets.
- [ ] Add Netty resource excludes in Gradle packaging and confirm the existing INTERNET/ACCESS_NETWORK_STATE permissions remain present.
- [ ] Update architecture and README to describe the actual TLS-first, optional-plaintext, end-to-end encrypted relay.
- [ ] Run `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, and `:app:bundleRelease` on the final branch HEAD.
- [ ] Review the final diff and explicitly record any behavior that requires physical multi-device validation.

## Self-review

- Every request section maps to a task: build/manifest (Task 4), MQTT identity/topics/failover (Tasks 1–2), bridge and network state (Tasks 1 and 3), service/UI/chat (Task 4), tests (Tasks 1–4).
- HMAC closed-channel topic derivation intentionally supersedes raw SHA-256(password-derived input) because HMAC avoids making low-entropy password guessing trivially testable from a captured topic; public topic is stable and explicit.
- TCP fallback intentionally remains opt-in because a plaintext transport leaks packet header metadata even though payloads remain encrypted.
- Existing manager/service/router integration is extended, not duplicated.
