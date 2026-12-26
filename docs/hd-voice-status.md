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
4. Add Opus bitrate/FEC/loss adaptation and receiver PLC/jitter-buffer integration.
5. Validate capture/playback on multiple physical Android devices, including BT headsets and noisy environments.

CI compilation and device tests are required before describing HD voice as production-ready. Android platform NS, AEC and AGC availability varies by device; none can guarantee a noise-free signal.
