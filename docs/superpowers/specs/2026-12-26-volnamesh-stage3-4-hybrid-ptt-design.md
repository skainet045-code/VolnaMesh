# ВолнаMesh — дизайн объединённого этапа 3+4: гибридный транспорт и PTT

Дата: 2026-12-26

## Цель

Подключить существующий transport-independent MeshPacket к реальным каналам BLE GATT, Wi-Fi Direct и необязательному интернет-шлюзу MQTT, а также реализовать потоковый низкобитрейтный PTT-аудиотракт на Kotlin. Результат должен работать без собственного сервера и аккаунта в автономном режиме; при наличии интернета MQTT-маршрут расширяет Mesh, но не становится обязательным.

## Текущее основание

Работа ведётся поверх ветки `stage-2-mesh-protocol` (commit `0b874148f3345e4aa84056bdf7a22313a1fcdd7b`). PR №1 и PR №2 пока открыты и не слиты в `main`. Существующие API: `MeshPacket`, `MeshPacketCodec`, `MeshPayloadType`, `PacketFragmenter` / `PacketReassembler`, `MeshPayloadCipher`, `MeshPacketEncryption` и `PacketDeduplicator`. Названных в новом промте `MeshCryptoManager` и `MeshRouter` пока нет; `MeshRouter` будет добавлен как единственная точка дедупликации и relay поверх существующих классов, а crypto API будет расширен без переименования работающих классов.

## Подходы

1. Только BLE + Wi-Fi Direct: полностью автономно, минимум раскрытия метаданных, но не выполняет запрос на интернет-маршрут.
2. BLE + Wi-Fi Direct + публичные MQTT-брокеры TLS: выбранный вариант. Не требует собственного сервера, аккаунта или SMS; позволяет интернет-мост. Цена — зависимость от стороннего публичного брокера, отсутствие гарантированной доступности и видимость части сетевых метаданных.
3. Собственный брокер: можно настроить ACL и доступность, но противоречит требованию не администрировать сервер.

Выбран вариант 2. Термин «без серверов» означает отсутствие собственного/обязательного сервера; публичный MQTT broker — это сторонний сетевой сервис. Публичные брокеры являются best-effort и не подходят как гарантированный канал SOS или критической связи.

## Архитектура транспорта

- `MeshTransport` задаёт идентификатор, состояние, входящий Flow<MeshPacket>, suspend send и start/stop.
- `MeshRouter` принимает входящие пакеты из любого транспорта, выполняет packetId deduplication один раз на узел, применяет TTL/политику relay, передаёт локально адресованные пакеты подписчикам и рассылает разрешённые пакеты через другие доступные транспорты. Источник пакета исключается из немедленной обратной пересылки.
- `HybridTransportManager` владеет BLE, Wi-Fi Direct, Bluetooth Classic RFCOMM fallback и MQTT транспортами, агрегирует их состояния через StateFlow и управляет bridge policy.
- BLE выполняет service-UUID filtered discovery, advertisement и GATT write. Дальнобойный AdvertisingSet/Coded PHY выбирается только при раздельно подтверждённой поддержке; иначе применяется legacy advertising. ScanFilter повышает устойчивость фонового сканирования, но не отменяет системные/OEM ограничения.
- BLE GATT соединения используют сериализованные очереди, согласование MTU и фрагментацию поверх существующего PacketFragmenter. Ошибки GATT/разрыв соединения не блокируют другие узлы.
- Wi-Fi Direct поднимает локальный socket transport в P2P-группе. Он является предпочтительным путём для PTT и крупных пакетов; соединение используется только в активном режиме/по запросу.
- Bluetooth Classic RFCOMM остаётся дополнительным fallback высокоскоростного point-to-point канала, если Wi-Fi Direct недоступен или не проходит соединение. Он не заменяет BLE discovery и должен использовать сериализованные socket writes.
- MQTT использует асинхронный клиент по TLS на 8883, broker failover с ограниченным backoff, без credentials. Внешний bridge default ON, но автоматически отключается в battery-low режиме и вручную отключается пользователем.
- MQTT topic не содержит channelName. Закрытые каналы используют PBKDF2-HMAC-SHA256 с отдельной случайной 16-byte channel salt; из master key раздельно выводятся AES-GCM и HMAC routing keys. Opaque topic id получается HMAC-SHA256. Salt и параметры канала должны входить в out-of-band channel invite. Это не ACL: если topic id утечёт, посторонний сможет подписаться, однако AES-GCM сохраняет конфиденциальность payload. На публичных брокерах также раскрываются IP клиента, время, размер и частота сообщений.
- В MQTT поверх TLS публикуется зашифрованная envelope с целым encoded MeshPacket, чтобы не раскрывать открытые packet headers. TLS проверяет сертификат брокера; запрещены trust-all и отключение hostname verification.
- Каждая MQTT-публикация дедуплицируется тем же MeshRouter по packetId; TTL relay и bridge direction используют один путь, исключая петли.
- `ONLINE_HYBRID` означает активное соединение с интернет-брокером и локальный Mesh; `OFFLINE_MESH` — работа локальных радио-транспортов без активного MQTT. Состояние доступности сети не приравнивается к успешному MQTT connect.

## Криптография и идентичность

- Постоянный senderId — 8 случайных байт, хранящихся в зашифрованном виде через Android Keystore (AES-GCM); позывной хранится в той же зашифрованной записи. Номер телефона, SMS и аккаунты не используются.
- Существующие MeshPacket wire values 1–5 неизменны. `PTT_AUDIO` и `VOICE_NOTE` получают новые значения 6 и 7.
- AES-GCM 256-bit с уникальным 96-bit nonce и 128-bit tag. Закрытый channel key выводится из парольной фразы и передаваемого channel salt; plaintext пароля не записывается в обычные preferences.
- Открытый канал по определению не обеспечивает секретность от посторонних. Наличие AES-GCM-обёртки не должно описываться как приватность открытого канала.
- senderId является стабильным идентификатором узла, но сам по себе не является криптографическим доказательством личности. Shared-channel encryption доказывает знание общего секрета, а не уникальную личность участника.

## Энергосбережение и service lifecycle

- Активный экран/PTT: BLE scan low-latency и короткий интервал advertising.
- Экран выключен: balanced/low-power discovery с duty cycling; точное поведение остаётся под контролем Android/OEM.
- Battery low: bridge и агрессивное сканирование отключаются, остаётся экономный локальный Mesh.
- `MeshForegroundService` обновляет уведомление с peer count и ONLINE/OFFLINE состоянием. connectedDevice FGS используется для активного радио-соединения; microphone FGS запускается только при выданном RECORD_AUDIO и явном пользовательском PTT-контексте. Автозапуск микрофона из background не допускается.

## Голосовой тракт

- Kotlin IMA ADPCM без native dependency, mono PCM16, 8 kHz по умолчанию. 4-bit ADPCM даёт примерно 4 KiB/s речи. Codec API сохраняет точную длину семплов и обрабатывает некорректные блоки строгими проверками.
- Recorder использует AudioRecord/VOICE_COMMUNICATION, включает NoiseSuppressor и AcousticEchoCanceler только при поддержке. RMS/dB публикуется в StateFlow.
- Кадры аудио по 200 ms упаковываются в MeshPacket с PTT_AUDIO либо VOICE_NOTE. BLE — best-effort low-rate/short bursts; Wi-Fi Direct предпочтителен для живого потока; MQTT доступен только при активном bridge и интернете.
- Player использует AudioTrack и ограниченный jitter buffer на 1–2 кадра. Голоса не смешиваются: очередь сериализует воспроизведение по говорящим и показывает занятие эфира. Это локальная координация воспроизведения, а не гарантия глобального радиопротокола floor-control.
- Roger Beep генерируется локально как два тона; тактильный сигнал использует VibratorManager либо совместимый fallback.

## Цели и не-цели

Цели: реальные транспортные адаптеры и маршрутизация; BLE SOS beacon; Wi-Fi Direct и RFCOMM fallback; MQTT bridge; корректный BLE fallback; потоковый ADPCM PTT; ограничения ресурсов/очередей; unit-тесты и документация.

Не-цели этапа: Compose экран рации/радара/SOS-компаса; Room history; APK sharing; UI для управления каналами; production SLA публичных MQTT brokers; гарантированная дальность радиосвязи; глобальная распределённая гарантия «один передающий» без выделенного протокола floor-control. UI и локальная передача APK остаются на этапе 5, чат/Room/release hardening — на этапе 6.

## Проверки

- Unit: packet type wire compatibility, codec edge/corruption vectors, channel KDF/topic determinism and salt separation, encrypted MQTT envelope, router dedup/TTL/bridge loop prevention, voice codec round-trip and signal quality, speaker queue, power mode policy.
- CI: testDebugUnitTest, lintDebug, assembleDebug, assembleRelease.
- Runtime device matrix: Android 8–15, BLE-only fallback, Coded PHY-capable and legacy BLE devices, Wi-Fi Direct owner/client, MQTT TLS broker reachable/unreachable, permission denied, screen off, battery low, PTT start/stop and call interruption.
- CI success proves compilation/unit/lint only; actual peer-to-peer RF interoperability still requires at least two physical Android devices.
