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

Task 3 RED: run 51843165178 failed at compileDebugUnitTestKotlin due to missing BleCapabilities/BleScanPolicy types (expected missing-feature failure).
Task 3 implementation: commit fa53ad3987830c6621152c48df87a1494dcab84d added separate Coded PHY/Extended Advertising capability policy, adaptive low-latency/balanced/economy scan policy and a bounded CRC32 BLE fragment frame codec. Commit 1b9c4e23dd1af06bb1cc097353923684e70d570b added BLE advertiser/scanner/GATT transport with SERVICE_UUID filter, Long Range conditional request, legacy fallback and actual PHY reporting. Lint initially reported MissingPermission at system APIs; commit 9d9906ab17bdb0ac9c8d8f40c817a29de719672b added class-scoped MissingPermission suppression after runtime permission validation. Run 51844043838 (base 2a04b927) reports unit tests SUCCESS and lint SUCCESS; debug/release APK build still under way at last poll.
Task 4 implementation: commit 7dffcd41d72baca9a73b60e922a9f1e1e0a7b5b1 added WifiDirectTransport and SocketFrameCodec. Initial compile found wrong WpsInfo package and missing coroutine isActive import. Commits be7c2c605f2786cad00b08dd725c12509b7c0202, 75dc4916726040f15a6b9577f63ce309ebf0ee69 and 2a04b927d66121d9364ee083d60d891362a2d7f3 corrected permission guard, coroutine activity and Wifi WpsInfo package. CI for 2a04b927 reports unit tests SUCCESS and lint SUCCESS; full APK build still running at last poll.
Task 6 RED: run 51844197084 failed only because VoiceCodec was not yet implemented (expected missing-feature failure). Commit 25e546d9c5357038dfefbacae23095aa24432f9a adds pure-Kotlin IMA ADPCM codec and strict VoiceFrame binary codec. Awaiting full CI verification.

Task 5 RED: policy and manager tests were added in commits 024d43ccdd4c8d1adfa75f991c3765bb78defbd9, 3fed44d8e990aef89255a4613192d0a08b5e3e1f and 5d47e6167d32b4be73ecbe521cf69ebcd84483ac.
Task 5 implementation: commit afa0b6fab5257ee65e4781a526f7976b32d07e65 adds BatteryStatus, BatteryPowerPolicy, NetworkMode, HybridTransportPolicy, MeshTransport channel-topic configuration and HybridTransportManager. Manager starts BLE/Wi-Fi locally, starts MQTT only with validated internet + user toggle + battery >15%, routes packets through one dedup/TTL MeshRouter, and publishes ONLINE_HYBRID only when MQTT and local Mesh are connected. Awaiting CI.
Task 6 codec follow-up: commit 64d9f6dc8ee5f5a5999598861e94922a520a91db improved IMA ADPCM initial step adaptation after VoiceCodecTest exposed a peak error above 12,000; current CI is being checked.
