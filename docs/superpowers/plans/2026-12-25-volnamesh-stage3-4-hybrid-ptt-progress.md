# SDD ledger — plan: docs/superpowers/plans/2026-12-25-volnamesh-stage3-4-hybrid-ptt-plan.md

Base: stage-2-mesh-protocol @ 0b874148f3345e4aa84056bdf7a22313a1fcdd7b
Working branch: stage-3-4-hybrid-transport-ptt
Execution constraint: GitHub connector only; no local terminal/worktree. Branch isolation is provided by the GitHub branch; verification runs in GitHub Actions.
Ruling: Keep Bridge Mode default ON, as explicitly requested, and document public broker risk — preserves the product requirement; a shared broker can expose metadata and delivery is best-effort.
Ruling: Treat public MQTT as optional relay, not reliable/private transport — both broker providers describe public endpoints as shared test services.
Ruling: Add MeshRouter because the actual stage-2 source tree has PacketDeduplicator but no MeshRouter — avoids depending on a nonexistent class.
Ruling: Keep live PTT frames at approximately 40 ms and voice-note chunks at 200–400 ms — lowers PTT latency while preserving the requested larger voice-note segments.
Pre-flight: PR #1 and PR #2 remain open and unmerged; branch base is PR #2 head to preserve stage order. No main or existing PR was mutated.

Task 1 RED: run 51841732652 failed at compileDebugUnitTestKotlin because ChannelKeyDerivation, MeshRouter and MeshTransportId did not exist (expected missing-feature failure).
Task 1 implementation: commit 388e1ec93fa0c4c4420facdf75385ce14a7972c3 adds MeshRouter, transport IDs, PBKDF2/HMAC topic derivation, Android Keystore identity storage and payload type IDs 6–7. Awaiting post-implementation CI verification.

Task 2 RED: run 51842337636 attempt 2 failed at compileDebugUnitTestKotlin because MqttTopicResolver did not exist (expected missing-feature failure).
Task 2 implementation: commit 31476f6c9988fa0e9a28aefe4e05c49b6940112f added MeshTransport, MqttTopicResolver, public TLS broker pool, Paho 1.2.5 dependency and MQTT transport. Follow-up commit 53196451821ce1a5aecaf278805f7dda32d496ac serializes reconnect lifecycle and avoids reconnect races. Awaiting green CI.
