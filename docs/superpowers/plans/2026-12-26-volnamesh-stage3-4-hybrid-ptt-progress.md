# SDD ledger — plan: docs/superpowers/plans/2026-12-26-volnamesh-stage3-4-hybrid-ptt-plan.md

Ruling: Use the isolated remote GitHub branch `stage-3-4-hybrid-ptt` instead of a local Git worktree — the user explicitly requires all work to stay in ChatGPT/GitHub, with no local computer or terminal. Cost if wrong: less local tooling and no direct device execution; CI remains the build/test authority.

Ruling: Keep Bluetooth Classic RFCOMM as an additional high-rate fallback — the earlier project specification and current ARCHITECTURE.md already require it, and the new prompt extends rather than replaces the earlier requirements. Cost if wrong: a larger Stage 3 implementation surface.

Ruling: Keep public MQTT bridge default ON, matching the latest explicit prompt, but document that public brokers are third-party servers and best-effort; do not make SOS delivery depend on MQTT. Cost if wrong: internet metadata leaves the device until the user disables the bridge.

Ruling: Use PBKDF2-HMAC-SHA256 plus key separation/HMAC topic IDs instead of the pasted static SHA-256 concatenation — static hashing permits fast offline guessing for low-entropy channel passwords. Cost if wrong: extra CPU and channel-invite salt distribution complexity.

Pre-flight: Task 1 MeshRouter output is consumed by Task 7 HybridTransportManager; source-transport exclusion and RouteDecision must remain the shared contract.
Pre-flight: Task 2 ChannelKeyDeriver and MqttPacketEnvelope outputs are consumed by Task 6 InternetMqttTransport; KDF salt and topic IDs must remain deterministic for a shared channel invite.
Pre-flight: Task 3 MeshTransport and BLE fragment framing are consumed by Tasks 4, 5, 6, and 7; all adapters must emit the same TransportPacket shape.
Pre-flight: Task 4 BLE and Task 5 Wi-Fi Direct/RFCOMM are independent concrete adapters consumed by Task 7.
Pre-flight: Task 6 MQTT is consumed by Task 7; MQTT connectivity is distinct from general network availability.
Pre-flight: Task 8 VoiceCodec and VoiceFrame are consumed by Task 9 PTT recorder/player; preserve exact sample count.
