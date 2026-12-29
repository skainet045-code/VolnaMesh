# Nickname-only decentralized messenger architecture

Status: proposed architecture contract  
Tracks: [issue #25](https://github.com/skainet045-code/VolnaMesh/issues/25)

## Product invariants

1. A new user enters one nickname. No email, phone, SMS, password, OAuth, or account at a VolnaMesh service.
2. The app creates a Nostr secp256k1 identity locally. The public key is the stable account identifier; the nickname is editable display metadata and is not an authenticator.
3. Private keys remain on-device, encrypted with Android Keystore. Export/recovery is explicit and user-controlled; no silent cloud escrow.
4. The core messenger has no required VolnaMesh-hosted backend and no paid API/SDK.
5. Internet messaging uses open Nostr protocols over WebSocket to multiple user-configurable relays. Relays are independent third-party nodes, not a VolnaMesh server. The app must tolerate relay outages, filtering, quotas, and policy changes.
6. BLE and Wi-Fi Direct remain a separate nearby/offline transport. Internet DMs must not be routed through the Mesh packet router.
7. Calls should prefer direct WebRTC peer-to-peer media. Nostr relays can carry signaling, but they do not guarantee connectivity. STUN helps discover direct paths; networks that block direct connectivity may require TURN. TURN must be optional and self/community-operated if the user wants no paid provider.
8. Media/file transfer must not require a proprietary paid upload API. Support replaceable Blossom/NIP-96-compatible community endpoints and direct peer transfer where practical; explain that public storage availability is not guaranteed.

## Existing implementation baseline (main)

- `NostrIdentityStore` already creates a secp256k1 identity lazily and stores the secret encrypted under an Android Keystore AES-GCM key.
- It exposes public-key hex/npub and an explicit nsec backup export method.
- `LocalProfileStore` already stores a locally encrypted call-sign/nickname (1–32 characters), but it is currently separate from the Nostr identity.
- `MainActivity` currently gates entry on permissions, not on a nickname-only identity setup.
- `ProfileScreen` edits the Mesh call-sign; it does not yet provide a unified internet-messenger profile.
- Nostr relay defaults and STUN candidates are in `DefaultNetworkConfig`; media origins are currently a static provider list and need to become configurable/replaceable.
- NIP-17/NIP-59 DM sending, receive validation, durable outbox and retry already exist; message history sync, richer profile discovery, media, groups and calls remain incomplete.

## Target architecture

### Identity and profile

- First-run flow: nickname input -> validate/normalize -> create/load local Nostr key -> persist nickname -> show public npub and optional QR.
- No remote registration call. No email/phone collection.
- Keep the Mesh node ID and Nostr public key distinct; expose both with clear labels.
- Add explicit encrypted backup/export and import/recovery UX. Warn that losing both device and backup loses the identity.
- Publish/read NIP-01 profile metadata (kind 0) through relays, while keeping the local nickname usable offline. Treat metadata as untrusted and validate size/content.

### Direct messaging

- Continue NIP-17 kind-14 rumors wrapped with NIP-59 kind-13 seals and kind-1059 gift wraps.
- Keep relay acceptance, recipient delivery, and read receipts as separate states. Do not infer delivery from a relay OK.
- Support relay sets per user/contact, backfill with appropriate time-window handling, pagination, deduplication and retry.
- Define explicit semantics for edits, deletes, reactions, replies and disappearing messages before adding UI.

### Groups and channels

- Evaluate established open Nostr group protocols and their current interoperability status before implementation. Do not invent a proprietary protocol and label it compatible.
- Separate private group membership/key rotation from public channel publishing.
- Define moderation, invite, block and abuse controls.

### Media and files

- Keep message content end-to-end encrypted; upload encrypted blobs only.
- Use resumable/chunked transfer, content hashes, size/type limits and authenticated download.
- Offer configurable public/community storage endpoints, and nearby peer transfer when possible.
- Do not promise permanent availability from public endpoints.

### Calls

- Use WebRTC peer-to-peer audio/video and Nostr relay signaling.
- Test ICE/STUN across carrier NAT, home Wi-Fi and restrictive networks.
- Make TURN optional and configurable; a fully serverless call cannot be guaranteed on every network.
- Do not integrate a paid calling provider as a hidden dependency.

## Delivery sequence

1. Resolve the independent NIP-59 fixture regression and keep CI green.
2. Implement unified nickname-only first-run onboarding using the existing local profile and Nostr identity stores.
3. Add profile metadata publishing/discovery and contact lookup by npub/QR.
4. Finish direct-message history sync, relay management and honest delivery/read states.
5. Add protocol-reviewed groups/channels.
6. Add encrypted media/file transfer with configurable community storage and peer fallback.
7. Add WebRTC 1:1 calls, then group calling only after reliability/security review.
8. Add multi-device strategy, encrypted backup/import, notification delivery and privacy/abuse controls.
9. Validate on real Android devices and independent Nostr clients.

## Non-goals / honest limitations

- No design can guarantee a free, always-available public relay, media host, push gateway, or TURN service.
- Android push delivery may use platform infrastructure; if avoiding all third-party push services, notifications while the app is force-stopped/backgrounded may be delayed or unavailable. Foreground relay connections and periodic sync have battery/OS limits.
- Peer-to-peer calls and files may fail behind restrictive NAT/firewalls without a TURN relay.
- A nickname alone is not globally unique or proof of identity. The public key is the account identity; users need QR/npub verification to avoid impersonation.
- Restoring an identity on another device requires the user to transfer/import the private key or use a separately designed secure multi-device protocol.

## Security requirements

- Never log or commit nsec/private key material, backup phrases, keystore data or passwords.
- Do not put private keys into shared preferences in plaintext.
- Verify NIP-01 event IDs/signatures before processing protocol messages.
- Bound all event, profile, file and relay input sizes.
- Document trust boundaries and threat model before enabling group messaging or calls.
