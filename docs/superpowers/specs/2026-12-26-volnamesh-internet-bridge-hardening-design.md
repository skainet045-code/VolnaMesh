# VolnaMesh Internet Bridge Hardening — Design

**Date:** 2026-12-26

## Intent

Complete the existing Internet MQTT bridge and make its identity, bridge preference, DM addressing, delivery-origin UI and reconnect behavior durable and observable. The app remains offline-first and does not add phone/email registration, SMS verification, a proprietary backend, or a new account service.

## Current state found on `release/v1.0.0`

- `InternetMqttTransport` already uses Eclipse Paho `MqttAsyncClient`, publishes encoded `MeshPacket` bytes, subscribes to configured channel topics, and reconnects through `PublicBrokerPool`.
- `PublicBrokerPool` already contains three public TLS endpoints and has optional TCP/1883 endpoints, but plaintext fallback is disabled by default.
- `MeshPacketEncryption` is applied by chat/audio producers before the encoded packet reaches the transport. The MQTT adapter must not double-encrypt.
- `HybridTransportManager` already coordinates BLE, Wi-Fi Direct, MQTT and a single `MeshRouter`; the replay store prevents duplicate relay across transports.
- `MeshSystemMonitor` already uses `ConnectivityManager.NetworkCallback`; `MeshForegroundService` already starts the manager and observes network state for its notification.
- The top app bar already has an ephemeral Bridge Mode switch. Profile settings do not expose it, and its preference is not durable.
- Chat rows already have a `routeLabel`, but inbound packets are stored with an unconfirmed placeholder because ingress transport metadata is discarded.
- Node identity is already an anonymous, persistent 8-byte ID derived from an Android Keystore public key. MQTT client ID currently changes per process and is limited manually to 23 characters.

## Approaches considered

1. **Replace Paho with HiveMQ MQTT Client.** Rejected: the project already has a working Paho v3 async implementation, so replacing the client adds migration and dependency risk without closing the actual gaps. Paho core does not require the Android LocalBroadcastManager service adapter.
2. **Keep Paho and complete missing production integration.** Chosen: durable anonymous MQTT identity and bridge preference via Preferences DataStore, DM topic subscriptions, stable failover/backoff, delivery-origin metadata, and UI wiring. This reuses the tested transport and router.
3. **Keep the current state unchanged.** Rejected: identity and bridge preference are not durable, direct messages share channel topics, and chat discards ingress transport information.

## Security and protocol decisions

- Store the current node ID (the existing 8-byte identity rendered as 16 lowercase hex characters) plus a persistent `volna_<UUID>` MQTT client ID in Preferences DataStore. No personal identifiers are collected.
- Keep TLS/8883 as the default. TCP/1883 remains an explicit opt-in only: plaintext exposes Mesh header metadata such as sender/recipient IDs to network observers even though payloads are AES-GCM encrypted.
- Keep private-channel topic IDs HMAC-SHA256 keyed with the PBKDF2-derived channel key. Do not replace with raw SHA-256(channelName + password): that enables offline guessing of weak phrases. A topic ID is never broker ACL.
- Add DM routing to `volnamesh/v1/dm/<sha256(recipientId)>`; clients subscribe to their own DM topic and publish to the recipient's DM topic.
- MQTT forwards already-encrypted `MeshPacket` envelopes unchanged. QoS 1 is broker delivery semantics, not an end-device acknowledgement.
- A packet with TTL 1 may be forwarded once with TTL 0; TTL 0 is not forwarded further. Dedupe remains in the existing `MeshRouter`/replay store.

## UI and runtime behavior

- `MeshForegroundService` continues to own manager lifecycle.
- The validated default Internet state comes from `ConnectivityManager.NetworkCallback`; only `NET_CAPABILITY_INTERNET` + `NET_CAPABILITY_VALIDATED` count as Internet.
- `isInternetGatewayEnabled` defaults to true and is stored in DataStore; the top-bar and Profile switches share the same StateFlow.
- Inbound packet delivery includes the ingress transport. Chat labels MQTT packets as `Интернет` and local packets as `Mesh • N hops`, where hop count is derived from the protocol's default initial TTL.

## Non-goals / limits

- No guarantee that public brokers are reachable from every country/network, no broker ACL/SLA, and no delivery acknowledgement from the destination application.
- No physical BLE/Wi-Fi/MQTT interoperability guarantee from hosted CI.
- No claim that a calculated hop count is independently authenticated; it is derived from the Mesh TTL field.
