# ВолнаMesh

**ВолнаMesh** — Android-приложение для автономного Mesh-общения между находящимися рядом телефонами. Основной сценарий работает без мобильного интернета, облачного аккаунта, SMS или собственного серверного backend.

Связь строится из нескольких независимых транспортов: BLE для обнаружения соседей и коротких пакетов, Wi-Fi Direct для локальных высокоскоростных потоков и опционального MQTT-моста через интернет. Дальность, скорость и стабильность зависят от радиосреды, аппаратных возможностей, Android и прошивки производителя.

## Технологии

- Kotlin, Coroutines, StateFlow, JDK 17
- Jetpack Compose + Material 3
- Clean Architecture + MVVM, Hilt
- BLE ScanFilter по UUID приложения, GATT-фрагментация с CRC32
- Bluetooth 5 Long Range: Coded PHY + Extended Advertising при совместимой аппаратной поддержке, legacy fallback
- Wi-Fi Direct + ограниченные length-prefixed TCP frames
- Опциональный Eclipse Paho MQTT over TLS (8883) через публичные тестовые брокеры
- MeshRouter, TTL relay, packet-ID дедупликация
- AES-256-GCM, PBKDF2-HMAC-SHA256, HMAC topic ID
- IMA ADPCM 4-bit, AudioRecord, AudioTrack, optional NoiseSuppressor/AEC
- Foreground Service с отдельным подключением microphone FGS type только на время пользовательской PTT-сессии

## Требования

- Android 8.0+ (minSdk 26)
- Android SDK 35 (compileSdk / targetSdk 35)
- JDK 17
- Gradle 8.13

## Сетевой принцип

BLE и Wi-Fi Direct обеспечивают локальную сеть и не требуют доступа к интернету. INTERNET нужен для локальных Wi-Fi Direct sockets и опционального MQTT-моста; само разрешение не означает обязательную отправку данных в интернет.

MQTT использует публичные тестовые брокеры, например HiveMQ Public Broker и test.mosquitto.org, через TLS на порту 8883. Это общие сторонние сервисы best-effort доставки, не приватная инфраструктура и не production SLA. TLS защищает соединение телефон—брокер, но брокер может видеть topic и сетевые метаданные. Полезная нагрузка MeshPacket шифруется AES-GCM до MQTT-публикации. Opaque topic закрытого канала не является механизмом авторизации; закрытые каналы используют производный ключ, а безопасность зависит от стойкости парольной фразы. Открытый канал не является конфиденциальным.

Приложение не использует собственного backend, регистрации, номера телефона или SMS. Доступность публичных брокеров не гарантируется; при их недоступности локальная BLE/Wi-Fi сеть продолжает работать.

## BLE Long Range и ограничения фона

Адаптер независимо проверяет Coded PHY и Extended Advertising. В Turbo Coded PHY запрашивается только при наличии обеих возможностей; иначе используется legacy advertising с высоким запрашиваемым TX power. Фактический PHY отдельно отображается по GATT callback. TX_POWER_HIGH — запрос контроллеру, а не гарантия дальности или фактической мощности.

ScanFilter по UUID повышает адресность сканирования, но не отменяет Android/OEM ограничения фонового сканирования, Doze, App Standby, force-stop, отключённый Bluetooth или ограничения конкретной прошивки. Screen-on/PTT использует low-latency scan, screen-off — balanced duty-cycle; при заряде 15% и ниже или системном low-battery MQTT bridge отключается и BLE переходит в экономный режим. Непрерывное обнаружение при выключенном экране не гарантируется на всех Samsung, Xiaomi, HONOR и других устройствах.

## Аудио PTT

Голос передаётся как моно PCM16, сжатый собственным Kotlin IMA ADPCM 4-bit кодеком без нативной зависимости. Live PTT режется примерно на 40-мс фреймы для меньшей задержки; voice-note сегменты — примерно по 200 мс. Входящий поток расшифровывается AES-GCM, проходит ограниченный jitter buffer и очередь говорящих. NoiseSuppressor и AcousticEchoCanceler включаются только когда аппаратно доступны. Roger Beep синтезируется на устройстве и сопровождается короткой вибрацией.

Аудио hardware path необходимо проверить на реальных устройствах: hosted CI не может проверить микрофон, акустические эффекты, динамики, Bluetooth-гарнитуру или фактическую радиодальность.

## План разработки

1. **Основа Android** — структура, Gradle, Manifest/permissions Android 8–15, Hilt/MVVM, onboarding, tactical dark theme, battery/OEM guidance, foreground-service foundation, GitHub Actions.
2. **Mesh-протокол** — бинарный MeshPacket, serializer, фрагментация CRC32, bounded LRU-дедупликация, TTL relay, AES-GCM.
3. **Гибридный транспорт** — BLE Long Range/GATT, Wi-Fi Direct, optional MQTT bridge, MeshRouter, power policy, service integration.
4. **Аудио PTT** — IMA ADPCM, VoiceFrame, AudioRecord/AudioTrack, effects, speaker queue, jitter buffer, Roger Beep.
5. **Рация и полезные функции** — Compose PTT UI, каналы 1–99/закрытые каналы, radar, SOS-компас, офлайн-передача APK.
6. **Mesh-чат и релиз** — Room, личные/общие диалоги, голосовые сообщения, R8/ProGuard и подготовка RuStore release.

Этапы выполняются последовательно. Следующий этап начинается только после отдельной команды пользователя.

## Текущий статус

- Этап 1 подготовлен в PR #1 (stage-1-extended-onboarding).
- Этап 2 подготовлен в PR #2 (stage-2-mesh-protocol); его CI проходил unit tests, lint и APK builds.
- **Этапы 3–4: программная реализация завершена** в ветке `stage-3-4-hybrid-transport-ptt`, основанной на этапе 2. Для текущего HEAD `668cef77` GitHub Actions успешно выполнил unit tests, lintDebug, assembleDebug, assembleRelease и upload APK artifact (run `51847704614`).
- PR #3 остаётся draft и направлен на ветку этапа 2. Изменения не слиты в main.
- Осталась обязательная проверка на реальных Android-устройствах: BLE Coded PHY/фон, Wi-Fi Direct interoperability, микрофон/динамик/AEC и поведение OEM battery policies. Hosted CI не может заменить эти испытания.

## Разрешения и фоновые ограничения

Разрешения запрашиваются отдельно перед включением соответствующей функции. Android 13+ использует NEARBY_WIFI_DEVICES для Wi-Fi Direct; на Android 8–12 применяется разрешение местоположения для discovery. Bluetooth runtime permissions применяются начиная с Android 12. SOS-компас отдельно использует точное местоположение. Микрофон запрашивается отдельно при запуске PTT. Battery optimization и OEM autostart настраиваются самим владельцем устройства через системные экраны.

## Что пока не входит в транспортный инкремент

Bluetooth Classic RFCOMM не реализован в этой ветке. Публичные MQTT-брокеры не дают гарантированной доставки, broker-side privacy или ACL. Persistent history/dedup в Room, Compose UI рации, radar/SOS-компас, APK transfer и чат остаются этапами 5–6.

## Интернет-общение и режим «Интернет-Шлюз»

ВолнаMesh поддерживает гибридный маршрут BLE / Wi-Fi Direct ↔ MQTT:
- MQTT-клиент Eclipse Paho подключается к публичным брокерам по TLS на TCP 8883.
- Пул последовательно проверяет `broker.hivemq.com`, `test.mosquitto.org` и `broker.emqx.io`; при обрыве соединения запускается failover и экспоненциальный reconnect (1–30 секунд).
- MQTT clientId генерируется случайно в формате `volna_<random>` (до 23 символов). Телефон, SMS, e-mail и аккаунт не требуются.
- До отправки MeshPacket сериализуется целиком. Его полезная нагрузка должна быть зашифрована AES-GCM-256 через `MeshPacketEncryption`; брокер получает ciphertext и routing metadata.
- Для закрытых каналов используется PBKDF2-HMAC-SHA256 для ключа канала и HMAC-SHA256 для непрозрачного идентификатора топика. Имя топика не является ACL: публичный брокер всё ещё видит IP, clientId, время и размер сообщений.
- MeshRouter проверяет packetId, TTL и входной транспорт; при включённом шлюзе пакет может быть переслан между MQTT и локальным Mesh. TTL уменьшается на каждом relay.
- `ConnectivityManager.NetworkCallback` учитывает только сеть с `NET_CAPABILITY_VALIDATED`. Wi-Fi Direct сам по себе не считается доступом в Интернет.
- Фоновая служба запускает HybridTransportManager и показывает сетевой статус в уведомлении. UI содержит состояние сети и переключатель «Интернет-Шлюз» (по умолчанию включён).

### Безопасность и ограничения публичных брокеров

Публичные брокеры — best-effort инфраструктура общего пользования, не приватные серверы ВолнаMesh. У них нет гарантированных SLA, приватных ACL или гарантии доступности в конкретной стране/сети. Публичный брокер не делает канал конфиденциальным: конфиденциальность обеспечивается сквозным AES-GCM-шифрованием MeshPacket и секретом канала.

Незашифрованный MQTT TCP 1883 **выключен по умолчанию**: downgrade на plaintext может раскрыть метаданные и облегчить вмешательство в транспорт. Его можно включить только явной конфигурацией `PublicBrokerPool(allowInsecureTcpFallback = true)`; для реального использования рекомендуется оставить TLS-only.

Интернет-мост требует работающего Интернета у шлюзового устройства. Если у друзей нет сети, они могут обмениваться пакетами локально по BLE/Wi-Fi Direct; чтобы получить интернет-пакет, хотя бы один узел на пути должен иметь доступ к Интернету и включённый Bridge Mode.

### Проверка перед релизом

GitHub Actions unit tests/lint/build должны быть зелёными. Отдельно обязательны физические тесты минимум на двух Android-устройствах: BLE ↔ MQTT relay, MQTT ↔ BLE relay, смена Wi-Fi/мобильной сети, screen-off/foreground service, повторная доставка и TTL. Публичные тестовые брокеры не дают гарантии работы в российских сетях или при блокировках провайдера.
