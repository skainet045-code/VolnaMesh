# ВолнаMesh — этапы 3–4: гибридный транспорт и PTT-аудио

## Цель
Добавить три канала доставки (BLE, Wi-Fi Direct и optional Internet MQTT), общий маршрутизатор и полноценный аудиотракт Push-to-Talk. BLE/Wi-Fi должны работать без интернета; MQTT — дополнительный интернет-мост, а не условие работы приложения.

## Фактическая исходная точка
Ветка-основа: stage-2-mesh-protocol, commit 0b874148f3345e4aa84056bdf7a22313a1fcdd7b. PR #1 и PR #2 открыты и не слиты; main не содержит их изменений. В исходной ветке есть MeshPacket, MeshPacketCodec, MeshPayloadType, AES-GCM и PacketDeduplicator, но нет отдельного MeshRouter. Новый router будет добавлен поверх существующего протокола.

## Подходы
1. Offline-first Mesh с best-effort MQTT bridge (выбран). BLE обнаруживает соседей и несёт короткие пакеты, Wi-Fi Direct открывает локальный high-throughput socket по требованию, MQTT через публичные TLS-брокеры дополняет сеть при наличии интернета. Нет собственного backend, аккаунтов, SMS или регистрации.
2. MQTT-first. Проще объединять пользователей через интернет, но зависит от публичного брокера и противоречит автономному сценарию.
3. Собственный центральный сервер. Дал бы контроль над доставкой и доступом, но противоречит требованию не иметь собственного backend.

## Границы и решения
- MeshTransport передаёт ограниченные binary frames и публикует состояние и входящий поток. HybridTransportManager владеет lifecycle транспортов; MeshRouter выполняет дедупликацию и TTL-relay.
- Реализации: BleMeshTransport, WifiDirectTransport, InternetMqttTransport. MQTT — Eclipse Paho Java Client 1.2.5, TLS на 8883 и failover между публичными брокерами.
- MQTT best-effort. Публичные HiveMQ/Mosquitto endpoints общие и предназначены прежде всего для тестов; нет SLA, контроля ACL или конфиденциальности брокера. В MQTT видны routing topics и метаданные пакетов. Payload MeshPacket остаётся AES-GCM ciphertext. Закрытый топик получает непрозрачный HMAC-derived идентификатор, но топик не считается механизмом авторизации. Открытый канал публичен.
- Закрытые каналы используют PBKDF2-HMAC-SHA256, минимум 310 000 итераций, AES-256-GCM и HMAC для opaque topic. Надёжность пароля зависит от его энтропии; слабые пароли уязвимы к offline guessing.
- Persistent identity: random 8-byte node ID, хранение ID локально; закрытый профиль/секреты шифруются AES-GCM с ключом Android Keystore. Номера телефона, SMS и аккаунт не нужны.
- MeshPayloadType сохраняет wire values 1–5; добавляются PTT_AUDIO=6 и VOICE_NOTE=7.
- BLE проверяет Coded PHY и Extended Advertising раздельно. Turbo использует Extended Advertising + Coded PHY только при поддержке обоих; иначе advertising fallback legacy high-power. ScanFilter ограничен приложенческим SERVICE_UUID. setLegacy(false) и PHY_LE_ALL_SUPPORTED применяются при поддержке extended scanning. TX_POWER_HIGH — запрос, а не гарантия фактической мощности/дальности.
- BLE background scans не гарантируются при выключенном экране: ScanFilter не отменяет Android/OEM duty cycle, Doze, app standby, разрешения и user force-stop. Screen-on/PTT использует low latency; screen-off — balanced duty-cycle. Battery <=15% или ACTION_BATTERY_LOW отключает MQTT bridge и снижает BLE activity.
- Wi-Fi Direct создаёт локальную socket-сессию по требованию и ограничивает размеры и время ожидания frames. P2P IP route не считается интернетом.
- ConnectivityManager.NetworkCallback отражает internet network, но ONLINE_HYBRID выставляется только при фактическом MQTT connection и активном локальном Mesh.
- Foreground service использует connectedDevice для радио lifecycle. microphone FGS type добавляется только при явном PTT действии из видимого UI и наличии RECORD_AUDIO. Notification отражает peer count, internet bridge и battery mode.
- ADPCM IMA 4-bit без native зависимостей. 8 kHz mono даёт около 4 KB/s. Живой PTT кадрируется примерно по 40 ms для снижения latency; voice-note chunks используют 200–400 ms. AudioRecord VOICE_COMMUNICATION и NS/AEC включаются только при поддержке.
- Входящий звук получает bounded jitter buffer (2–3 коротких фрейма), sequence number, локальную очередь спикеров и статус занятого эфира. Глобальная бесконфликтная arbitration между разорванными mesh-сегментами не гарантируется.
- Roger Beep синтезируется локально, вибрация использует VibratorManager и fallback.
- Этап 3–4 не включает Compose UI, Room, radar/SOS compass, APK transfer или чат history — это этапы 5–6.

## Нефункциональные требования
- Kotlin, Coroutines, StateFlow, Hilt; JDK 17; compile/target SDK 35; minSdk 26.
- Все очереди GATT/socket/MQTT bounded и serialized; callbacks не блокируют main thread.
- Валидировать lengths до выделения больших буферов; ограничивать pending transfers, PTT queue и retry frequency.
- Тестировать routing, TTL, dedup, topic derivation, payload encryption, frame codec, ADPCM encode/decode, speaker queue и battery policy.
- Не обходить системные Bluetooth/Wi-Fi, notification, microphone или background execution restrictions.

## Критерии приёмки
1. BLE capability policy выбирает Coded PHY/extended или legacy fallback.
2. Scan использует SERVICE_UUID; screen/battery state влияет на duty cycle без обещаний гарантированного background discovery.
3. Wi-Fi Direct поднимает локальный TCP channel и обменивается ограниченными Mesh packets.
4. MQTT TLS transport умеет reconnect/failover, opaque channel topics и доставку Mesh ciphertext.
5. MeshRouter дедуплицирует packetId между BLE/Wi-Fi/MQTT, не создаёт relay loops и не forward-ит TTL<=1.
6. Bridge mode по умолчанию enabled, автоматически выключается на low battery и может быть выключен настройкой.
7. PTT_AUDIO/VOICE_NOTE используют совместимый с текущим MeshPacket codec.
8. IMA ADPCM tests проверяют размер, sample count и bounded reconstruction error.
9. Recorder/player используют аппаратные эффекты только при поддержке и не держат microphone FGS без активного PTT.
10. GitHub Actions выполняет unit tests, lint, assembleDebug и assembleRelease.
