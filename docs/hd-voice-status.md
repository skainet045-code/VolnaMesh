# HD voice implementation status

## Current transport behavior

- Existing PTT and voice notes continue to use the legacy ADPCM/VMV2 path.
- The receiver accepts both VMV2 ADPCM frames and VMV3 frames.
- VMV3 identifies its codec explicitly. Opus frames are mono, 48 kHz, 20 ms (960 samples).
- The sender has an opt-in 48 kHz Opus capture/encode path in `PttAudioRecorder`.
- The Opus sender path is deliberately disabled by default. It is enabled only when the injected `isHdVoiceNegotiated(channelId)` callback returns true.
- No production provider currently supplies a confirmed channel-wide negotiation callback, so normal app wiring remains on ADPCM.

## Compatibility and safety

Do not return true from the HD negotiation callback merely because one peer advertised Opus. A broadcast mesh needs a trustworthy, current roster or an explicit per-session acknowledgement from every intended receiver. If the roster is incomplete, a receiver is unknown, or negotiation expires, use ADPCM.

Voice notes remain on their existing protocol and are not changed by the HD PTT path.

## Remaining work

1. Add request/response semantics for encrypted Mesh CONTROL capability messages.
2. Track capability acknowledgements with sender identity, channel, session and expiry.
3. Define a reliable set of intended receivers before selecting Opus for a broadcast.
4. Complete encrypted CONTROL capability exchange and all-receiver acknowledgement wiring.
5. Validate adaptive Opus bitrate/FEC and receiver PLC/jitter behavior under controlled packet loss.
6. Validate capture/playback on multiple physical Android devices, including BT headsets and noisy environments.

CI compilation and device tests are required before describing HD voice as production-ready. Android platform NS, AEC and AGC availability varies by device; none can guarantee a noise-free signal.

## Adaptive bitrate and packet-loss recovery

The opt-in Opus encoder now has three profiles:

- HD: 32 kbit/s with in-band FEC enabled (5% expected-loss tuning).
- Balanced: 24 kbit/s with stronger FEC tuning.
- Resilient: 16 kbit/s with stronger FEC tuning.

The sender adjusts profiles using local transport-send duration and capture-queue drops. These are congestion indicators, not a measured end-to-end packet-loss rate or receiver feedback. It upgrades gradually after stable windows and downgrades immediately on congestion.

The receiver reorders packets per sender/session. For one missing Opus frame it attempts in-band FEC from the following packet before normal decoding; for short multi-frame gaps it uses Opus PLC, and for longer gaps it resets decoder state. ADPCM/VMV2 compatibility remains unchanged.

FEC and adaptive bitrate are implemented in the opt-in Opus path only. Since production-wide capability negotiation is still not wired, ordinary app sessions continue to use ADPCM. CI and real-device validation are still pending; these changes are not a claim of tested HD quality.

## Encrypted control protocol foundation

Added `VoiceControlMessageCodec` for versioned capability requests, capability acknowledgements and quality reports. The payload binds the message to a channel, random voice session ID, issue time and a maximum 60-second lifetime. Quality reports carry bounded loss, jitter and round-trip metrics. The authenticated sender identity and channel are supplied by the enclosing AES-GCM MeshPacket; the payload itself is intended for `MeshPayloadType.CONTROL`.

Added `VoiceNegotiationLedger` with strict all-intended-peer acknowledgement checks. It rejects acknowledgements from unknown peers, wrong channels/sessions and expired negotiations. Incomplete or empty recipient rosters always select ADPCM.

This is protocol and domain logic only at this stage. The ChatViewModel/transport CONTROL request-response flow, discovery of a complete intended-recipient roster, quality-report feedback loop and injection into the PTT recorder are not yet wired. Consequently production Opus remains disabled by default.

## Private PTT capability exchange wired

The chat screen now exposes a PTT start/stop control. For a selected private peer, the sender creates a short-lived session and sends a unicast `MeshPayloadType.CONTROL` capability request encrypted with the selected channel key and AES-GCM packet-header AAD. The receiver validates the channel/session/expiry, checks microphone permission and 48 kHz AudioRecord support, then sends a unicast encrypted capability ACK. The sender accepts an ACK only from the selected peer and only for the current channel/session before enabling Opus.

The PTT recorder now reuses the negotiated session ID in its voice frames and addresses PTT packets to that same private peer. If the ACK is missing, expired, or indicates legacy support, PTT starts in ADPCM. Channel broadcast PTT remains ADPCM because a complete channel roster is not available. Hardware-triggered PTT also remains ADPCM unless it has an explicit completed negotiation.

Quality reports are represented in the encrypted CONTROL codec but are not yet generated/consumed; receiver-side jitter/loss/FEC/PLC telemetry feedback and adaptive sender control based on that feedback remain outstanding. This does not yet prove end-to-end voice quality or successful operation on physical devices.


## Receiver quality feedback (implementation in progress)

- Opus receiver maintains bounded per-sender/session telemetry windows.
- Sequence gaps from the jitter buffer contribute to an observed loss estimate; arrival-spacing variation contributes to smoothed jitter. This is not an end-to-end RTT measurement.
- FEC recoveries, successful PLC concealments, and decode errors are counted separately.
- Reports are sent as encrypted `MeshPayloadType.CONTROL` QUALITY_REPORT packets to the originating sender, with channel/session/expiry checks.
- The active private PTT sender applies remote loss/jitter reports to its adaptive Opus bitrate profile (32/24/16 kbps). Stale or unrelated peer/session reports are ignored.
- Receiver reports are emitted after a bounded window of 25 received Opus frames; no periodic RTT probe has been implemented.
- Broadcast PTT remains ADPCM; this feedback path applies only to negotiated private Opus sessions.
- Unit tests have been added for telemetry and remote adaptation. GitHub Actions validation is pending; physical two-device and poor-network tests remain required.

## Receiver feedback adaptation hardening

Receiver reports now feed sequence-gap loss, smoothed arrival jitter, PLC frame count and decode errors into the sender's adaptive controller. A severe report (loss >= 8%, jitter >= 80 ms, at least two PLC frames, or any decode error) forces the resilient 16 kbps profile. Moderate loss/jitter/PLC selects balanced 24 kbps. FEC remains enabled for all Opus profiles.

After a remote congestion downgrade, the sender holds the selected profile for 50 subsequent 20 ms frames (about one second) before local stable windows can upgrade it. This prevents a few locally fast sends from immediately undoing evidence that the receiver is struggling. These thresholds are conservative heuristics, not a guarantee of speech intelligibility.
