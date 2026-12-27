# Архитектура ВолнаMesh

Проект использует **Clean Architecture + MVVM**. Экраны не зависят от конкретных сетевых API, транспортные ошибки не проникают в UI, а Mesh-маршрутизация не знает о физическом канале доставки.

`NodeIdentityStore` now creates a P-256 signing key in Android Keystore. The stable 8-byte `nodeId` is the first 8 bytes of SHA-256 over the X.509-encoded public key; the old random node ID is replaced once on upgrade, so previously shared peer IDs may need to be exchanged again. Outgoing SOS location payloads are signed with `SHA256withECDSA` over a domain-separated envelope that binds sender node ID, exact Mesh packet UUID, channel ID, coordinates, accuracy, and timestamp; the envelope is then encrypted with the closed-channel AES-GCM key. Receivers require an EC P-256 public key and verify packet sender ID, packet UUID, channel ID, public-key fingerprint, signature, and payload before displaying SOS. SOS timestamps are accepted only within a five-minute age window and a 30-second future-clock tolerance. The signature proves possession of the private key for that node ID, not a real-world identity. BLE service advertisements still carry an unsigned node ID and SOS flag; Radar labels these as unverified beacon claims and they must not be treated as proof of a real SOS. Key rotation/revocation and a public-key trust directory remain future work.

## Слои и пакеты

- **presentation** — Compose UI, Material 3, navigation, ViewModel и UI-state.
- **domain** — MeshPacket, MeshRouter, transport contract, network mode, voice-frame модели и use cases.
- **data** — BLE, Wi-Fi Direct, MQTT и audio hardware adapters.
- **core** — криптография, node identity, системный monitor сети/батареи и общие типы.
- **service** — Android Foreground Service и видимый lifecycle долгоживущего эфира.
- **di** — Hilt modules для транспорта, криптографии, аудио и системных служб.

## Локальная транспортная архитектура Mesh

MeshTransport унифицирует состояние, входящие бинарные пакеты и отправку. HybridTransportManager владеет только BLE и Wi-Fi Direct. MQTT не регистрируется в менеджере, не запускается им и не может быть ingress/egress для MeshRouter. Интернет-мессенджер Nostr имеет отдельный транспортный контур.

### BLE — обнаружение и компактные пакеты

- Сканирование использует ScanFilter по постоянному UUID службы приложения.
- Устройство отдельно проверяет поддержку LE Coded PHY и Extended Advertising.
- Turbo запрашивает primary/secondary PHY_LE_CODED и TX power HIGH только при поддержке обеих возможностей; иначе используется legacy advertising с TX power HIGH.
- ScanFilter/Extended scan используются, когда API и адаптер позволяют; при сбое расширенного сканирования выполняется fallback.
- GATT передача использует пакетную фрагментацию, MTU-aware payload, transfer ID, индекс/количество, totalSize и CRC32. GATT writes сериализуются per peer.
- Фактически согласованные TX/RX PHY показываются отдельно от аппаратной поддержки и запрошенного режима.
- SOS marker включается в advertising payload. BLE discovery остаётся best-effort в фоне: Doze и OEM ограничения не отменяются одним ScanFilter.

### Wi-Fi Direct — high-throughput локальный канал

- WifiDirectTransport инициализирует WifiP2pManager, публикует список обнаруженных соседей и соединяется с выбранным устройством.
- Group Owner поднимает TCP ServerSocket; клиент подключается к group-owner address.
- Кадры имеют 4-байтный length prefix; размер проверяется до выделения буфера, максимум 300 KiB.
- Socket IO работает на IO dispatcher и закрывается при disconnect/stop.
- Wi-Fi Direct является локальным P2P каналом, не считается интернетом и не гарантирует широкополосный доступ.

### MQTT implementation — изолирован от Mesh

- InternetMqttTransport и его DI provider сохранены как отдельная реализация, но не передаются в HybridTransportManager.
- MeshRouter отбрасывает MQTT как исходящий транспорт и отвергает MQTT ingress; даже если вызывающая сторона предложит MQTT среди доступных Mesh transport IDs, пакет туда не маршрутизируется.
- В Profile UI нет переключателя Internet Bridge. MQTT broker connectivity не меняет Mesh network mode.
- MQTT provider/implementation может быть удалён или повторно использован только в отдельном сценарии после проверки всех потребителей; он не является частью Mesh transport contract в runtime.

## Mesh-протокол, маршрутизация и защита

- MeshPacket сохраняет wire values payload types 1–5 и расширяется PTT_AUDIO=6, VOICE_NOTE=7.
- MeshPacketCodec ограничивает размеры, валидирует поля и отклоняет trailing bytes.
- MeshRouter дедуплицирует UUID между BLE и Wi-Fi Direct, исключает ingress transport, отклоняет MQTT ingress/egress и выполняет TTL relay только при TTL > 1.
- PacketDeduplicator — bounded in-memory LRU. Room на этапе 5B сохраняет зашифрованные chat packets, но не заменяет persistent replay cache для всех транспортных пакетов.
- Payload шифруется AES-256-GCM, 12-byte nonce, 128-bit tag. Routing/header metadata аутентифицируется через AAD, TTL не входит в AAD, потому что меняется при relay.
- Закрытый канал использует PBKDF2-HMAC-SHA256 (310 000 итераций) для AES-256 key и HMAC-SHA256 для opaque topic ID. Слабая парольная фраза допускает offline guessing; рекомендации по качеству пароля отобразит этап 5.
- Node ID — первые 8 bytes SHA-256 от X.509-кодированного P-256 public key, созданного и удерживаемого Android Keystore. Это компактный 64-битный routing ID, а не глобально уникальное доказательство личности; приватный ключ привязан к устройству. Частные значения профиля отдельно шифруются AES-GCM ключом Android Keystore.
- Открытый канал не является конфиденциальным. Его ключ — публичная совместимая ключевая фраза, а не секрет.

## Аудио PTT

- VoiceCodec реализует IMA ADPCM 4-bit на Kotlin: PCM16 mono 8/16 kHz, predictor/index header, packed nibbles, odd sample count.
- Live PTT использует около 40 ms на кадр; voice notes — около 200 ms на аудио-сегмент для снижения сетевой/кодековой задержки.
- VoiceFrameCodec включает sequence number, sample rate, sample count и длину encoded payload, проверяя границы перед чтением.
- PttAudioRecorder использует AudioRecord / VOICE_COMMUNICATION, ограниченную очередь передачи, RMS StateFlow и NoiseSuppressor/AEC только при аппаратной доступности.
- PttAudioPlayer расшифровывает PTT_AUDIO/VOICE_NOTE, использует 2-frame jitter prebuffer и bounded SpeakerQueue, чтобы не накладывать разные голоса.
- RogerBeep генерирует локальный двухтональный звук и короткую вибрацию.
- Audio hardware path и реальная акустика должны быть проверены на телефонах; unit tests/CI не могут проверить микрофон, AEC, динамик или radio performance.

## Foreground Service и разрешения

MeshForegroundService запускает local Mesh manager и показывает постоянное уведомление о локальном радиоэфире и числе найденных BLE/GATT узлов. Интернет-состояние Nostr не меняет состояние Mesh. Service использует connectedDevice для работы транспортов. microphone FGS type добавляется только по явному пользовательскому запросу PTT при выданном RECORD_AUDIO; после завершения захвата служба возвращается к connected-device type.

- Android 8–11: legacy Bluetooth runtime/location permissions согласно API и Wifi P2P discovery.
- Android 12+: BLUETOOTH_SCAN, BLUETOOTH_ADVERTISE, BLUETOOTH_CONNECT.
- Android 13+: NEARBY_WIFI_DEVICES, POST_NOTIFICATIONS.
- Microphone permission и microphone FGS type включаются только в PTT сценарии.
- INTERNET permission используется независимым Nostr messenger и другими интернет-функциями; Mesh-пакеты не используют Интернет-транспорт.
- Battery / OEM настройки пользователь меняет вручную через системные экраны; приложение не обходит Doze или ограничения платформы.

## Статус этапов 3–4

Программная реализация этапов 3–4 находится в draft PR #3 (`stage-3-4-hybrid-transport-ptt`). Для текущего HEAD `668cef77` GitHub Actions успешно выполнил unit tests, lintDebug, assembleDebug, assembleRelease и загрузку APK artifact (run `51847704614`). PR намеренно оставлен draft и не слит в main.

Перед эксплуатацией требуется аппаратная проверка минимум на двух Android-устройствах: BLE discovery/PHY, Wi-Fi Direct group formation и передача, PTT latency, качество аудио, NS/AEC, Bluetooth-аудиомаршрут и OEM фоновые ограничения. Успешная hosted-сборка не доказывает реальную радиодальность или качество звука.

## UI и локальная история (этапы 5A–6)

- Тактическая OLED-тема находится в `ui/theme`; четыре раздела приложения подключены через `VolnaMainHost`: Рация, Радар, Чаты и Профиль.
- ChatViewModel отправляет/принимает TEXT через HybridTransportManager и MeshPacketEncryption. Room сохраняет бинарный MeshPacket с AES-GCM ciphertext; открытый текст в БД не записывается. Схема Room v2 добавляет `packet_replay` через миграцию v1→v2, которая сохраняет существующую таблицу чата; destructive migration для этой базы отключена.
- Личные сообщения адресуются recipient node ID; открытые сообщения канала используют BROADCAST. Отображение реального transport-hop/RSSI для каждого chat packet пока не поддерживается API HybridTransportManager, поэтому UI не выдаёт предположительную метку маршрута за факт.
- Voice note capture подключён к PttAudioRecorder/VOICE_NOTE; PttAudioPlayer воспроизводит входящие voice frames в фоне. Отдельная история/предпрослушивание/визуализация voice note в чате ещё требует доработки.
- LocalProfileStore хранит позывной с AES-GCM/Android Keystore; NodeIdentityStore вычисляет постоянный 8-byte node ID из публичного P-256 ключа Android Keystore.
- R8 включён для release; правила сохранения Room, Mesh-протокола и Paho добавлены. Release APK ещё должен пройти minified build и проверку runtime после shrinker.
- RuStore signing, публикационные метаданные и release pipeline ещё не настроены; signing key нельзя хранить в репозитории.

Bluetooth Classic RFCOMM пока не реализован в интеграционной транспортной ветке.

## Текущий статус проверки

Изменения этапа 5A/5B находятся в draft PR #4, основанном на ветке этапов 3–4. CI проверяет unit tests, lint, debug/release APK. Реальная проверка Bluetooth, Wi-Fi, микрофона, GPS, OEM background policies требует физических устройств.

### BLE identity and discovery trust boundary

- BLE service data currently carries an 8-byte node ID and SOS flag without a cryptographic signature. A scan result is therefore an **unverified advertisement claim**, not proof of device identity or ownership of that node ID.
- A nearby device can copy another node's advertised ID or set the SOS flag. The current radar may collapse two physical advertisers that claim the same node ID; it must not be treated as an authenticated peer list.
- GATT connection success proves that a BLE link was established, not that the remote device cryptographically owns the advertised node ID.
- Do not use an advertised node ID alone as authorization for private messaging, trusted SOS handling, or key distribution. A future authenticated peer handshake must bind a fresh challenge, node ID, and public-key identity, and verify a signature before marking a peer as trusted.
- Current SOS beacon expiry is best-effort freshness only. It prevents stale markers from lingering; it does not authenticate the SOS sender or validate the truth of an SOS claim.


The signed SOS envelope uses magic `VMS1` / version 1 and is intentionally not backward-compatible with unsigned SOS payloads: receivers reject packets that lack a valid device signature. Existing installations migrate from their previous random node ID to the public-key-derived ID on first access; peers must exchange the new ID. This is a protocol/security migration and requires multi-device upgrade testing before release.

The current wire `nodeId` remains an 8-byte / 64-bit truncation to fit the existing BLE service-data format. It is a compact routing identifier, not a globally collision-proof identity namespace; a future protocol revision should move the full Mesh identity to at least 128 bits while keeping a separate short BLE discovery hint. Android Keystore private keys are device-local and are not portable through ordinary app-data backup; reinstall/device migration may create a new node ID and require peer re-exchange.


## Internet messenger: Nostr (release/v1.0.0)

Интернет-мессенджер — отдельный транспортный контур, не являющийся режимом HybridTransportManager. Его трафик не передаётся в BLE, Wi-Fi Direct, MQTT Mesh bridge или MeshRouter. Mesh/Radio продолжает использовать собственные модели каналов, transport и базу данных.

### Relay transport

- `NostrRelayPool` параллельно открывает WebSocket соединения к relay pool из `DefaultNetworkConfig`, хранит NIP-01 subscriptions и восстанавливает их после reconnect.
- Reconnect использует exponential backoff (2–60 секунд). Статус UI бинарный: SEARCHING/CONNECTED.
- `preferredRelays()` ранжирует подключённые relay по измеренному времени handshake. Это не ping/RTT и не гарантия успешной публикации.
- `publishEvent` отправляет EVENT во все открытые сокеты. NIP-01 OK ack correlation доступен в потоке подтверждений; OK подтверждает только принятие события relay, не доставку адресату.

### Identity, crypto, DM

- Identity использует secp256k1 x-only public key и BIP-340 Schnorr signatures. Секретный scalar хранится зашифрованным AES-GCM под ключом Android Keystore; nsec не выводится в UI.
- Новые личные сообщения используют NIP-17/NIP-59 gift wraps: unsigned kind-14 rumor, sender-signed kind-13 seal и ephemeral-signed kind-1059 gift wrap. Получатель проверяет подписи seal/gift wrap и адресный p-tag, затем проверяет canonical rumor ID.
- NIP-44 v2 реализует ECDH, HKDF, ChaCha20 и HMAC-SHA256. NIP-04 kind 4 поддерживается только для legacy receive compatibility; новые исходящие сообщения используют NIP-17.
- В relay публикуется зашифрованный gift wrap. Relay видит внешние метаданные события и адресный p-tag; NIP-17/NIP-59 не скрывает всю сетевую метаинформацию.

### Storage boundary

- `MessengerDatabase` — отдельный Room-файл `volnamesh_messenger.db`, независимый от `VolnaDatabase`.
- `msg_events` хранит зашифрованный Nostr event content/tags, а `msg_history` хранит локальную историю в AES-GCM ciphertext. Plaintext существует в памяти ViewModel после расшифровки.
- Текущая схема event cache не сохраняет полный подписанный raw event (в частности signature), поэтому она не является полноценным durable relay-sync cache или outbox.

### Current implementation gaps / release gate

- Чаты — MVP: список контактов синхронизируется из собственного NIP-02 kind 3 и сохраняется в Room; выбор контакта фильтрует историю по собеседнику. Поле recipient public key остаётся редактируемым для ручного ввода. Полноценные profile metadata/avatars, relay backfill и multi-device history sync ещё не реализованы.
- Локальная история восстанавливается из Room, но relay backfill/sync для нового устройства/после переустановки не реализован.
- Durable outbox: `msg_outbox` хранит полный подписанный kind-1059 event JSON (ciphertext), event ID, адресата, статус и retry metadata. Sender сохраняет запись до WebSocket publish. Runtime dispatcher — `NostrOutboxWorker`, который `VolnaMeshApp` планирует через WorkManager: немедленная one-time задача и periodic задача с интервалом 15 минут, ограничение CONNECTED и exponential backoff. Worker обрабатывает до 20 событий за запуск и повторяет тот же подписанный JSON/event ID. Только положительный NIP-01 OK переводит запись в ACCEPTED; это подтверждает принятие relay, не доставку адресату. `NostrOutboxProcessor` оставлен как dormant legacy-класс, не внедряется и не запускается приложением; его нельзя активировать параллельно с WorkManager. Doze/OEM могут отложить работу, а force-stop останавливает задачи до следующего запуска приложения.
- В текущем sender ACK ожидание подтверждает первый положительный OK; отказ relay, частичные ACK и состояние нескольких relay требуют отдельной модели.
- Blossom/NIP-96 media upload, WebRTC calls, полные profile metadata/avatars, onboarding/backup flow и multi-device history sync ещё не реализованы.
- Hosted CI проверяет компиляцию/unit tests/lint, но не заменяет тесты с публичными relay и реальными Android устройствами.
- RuStore signing secrets отсутствуют; CI release artifacts unsigned. PR #11 Draft/unmerged; main не изменять без отдельного разрешения.
