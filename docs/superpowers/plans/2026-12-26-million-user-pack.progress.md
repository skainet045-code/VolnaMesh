# Implementation ledger — docs/superpowers/plans/2026-12-26-million-user-pack.md

## Setup
- Isolated feature branch: `stage-6-user-pack`, created from `52b04c416dca2836e85e7a6e62c08ee919ccabc5`.
- Design spec: `docs/superpowers/specs/2026-12-26-volnamesh-million-user-pack-design.md`.
- Plan: `docs/superpowers/plans/2026-12-26-million-user-pack.md`.
- Pre-flight shared interfaces: PttAudioRecorder and RadioViewModel channel state are used by service-owned hardware PTT; HybridTransportManager and MeshTransport activity policy feed BLE/MQTT power profile; PttAudioPlayer state feeds service wake-lock lifecycle.
- Ruling: execution uses GitHub connector only, no local worktree/terminal is available — CI workflow is the executable verification environment; this means RED/GREEN feedback arrives asynchronously and device-only behavior cannot be validated here.
- Ruling: use platform `android.media.session.MediaSession` instead of adding MediaSessionCompat — minSdk is 26, platform API has the needed media-button callback, avoiding another dependency and receiver compatibility surface; trade-off is that old headsets still depend on OEM/platform dispatch.
- Ruling: screen-off microphone capture is supported only while a microphone foreground service was started from an eligible foreground Activity after RECORD_AUDIO grant — Android background-start rules cannot be bypassed; trade-off is an explicit permission/onboarding step.

## Task 1: policy tests
- Added test-first specs for PTT key state transitions, power profile auto/manual threshold handling, and audio route priority.
- Commits: `c01e044`, `fb72b58`, `5fb611c`.
- Initial CI was not triggered because the workflow branch filter excluded the new feature branch.
- Added `stage-6-user-pack` to push and pull_request branch filters in `.github/workflows/android.yml` (`cbedc4f`).
- Verification: waiting for CI association on the workflow-enabling commit; tests intentionally have no production implementations yet.

## Deferred verification
- Hardware volume keys, wired/BT/LE Audio headsets, screen-off microphone/playback, AudioManager route switching, battery transition and OEM autostart require physical Android devices.