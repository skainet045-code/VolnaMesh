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
- Foreground Service для активного Mesh, headset MediaSession, hardware PTT и ограниченного PARTIAL_WAKE_LOCK на время аудио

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

ScanFilter по UUID повышает адресность сканирования, но не отменяет Android/OEM ограничения фонового сканирования, Doze, App Standby, force-stop, отключённый Bluetooth или ограничения конкретной прошивки. Screen-on/PTT использует low-latency scan, screen-off — balanced duty-cycle; при заряде ниже 20% или системном low-battery автоматически включается профиль «Выживание»: MQTT bridge отключается, BLE переходит в ECO/экономное сканирование, локальная исходящая передача ограничивается SOS. Непрерывное обнаружение при выключенном экране не гарантируется на всех Samsung, Xiaomi, HONOR и других устройствах.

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

Функциональные блоки этапов 1–6 собраны в единую интеграционную линию версии 1.0.0. Интеграционный PR проходит общую CI-проверку; аппаратная валидация остаётся отдельным обязательным релизным gate.

## Статус версии 1.0.0

Ветка `release/v1.0.0` объединяет функциональные блоки всех шести этапов в одну release-candidate линию:

1. **Основа Android:** Kotlin/JDK 17, SDK 35, Hilt, MVVM, onboarding, разрешения и foreground service.
2. **Mesh-протокол:** бинарный MeshPacket, CRC32 fragmentation, TTL relay, packet-ID deduplication и AES-GCM.
3. **Гибридный транспорт:** BLE/GATT с capability-gated Long Range, Wi-Fi Direct и необязательный MQTT over TLS с тремя публичными брокерами.
4. **PTT:** IMA ADPCM, AudioRecord/AudioTrack, аппаратные NS/AEC при наличии, Roger Beep, очередь говорящих и аудиомаршрутизация.
5. **Рация и полезные функции:** четыре Compose-раздела Radio/Radar/Chats/Profile, SOS-компас, офлайн-передача APK, каналы и голосовые заметки.
6. **Чат и релизная подготовка:** Room persistence/replay protection, Hardware PTT, профили питания, OEM battery helper, ProGuard/R8, RuStore listing и CI APK/AAB.

Это интеграционная ветка и PR к `main`, а не уже опубликованный релиз. Не следует считать PR слитым до review и явного merge.

- CI для исходных интеграционных веток проходил отдельно; общий итоговый PR обязан пройти unit tests, lintDebug, assembleDebug, assembleRelease и bundleRelease на одном HEAD.
- Физические проверки обязательны: два телефона BLE↔MQTT, Coded PHY, гарнитуры и volume-key PTT, экран выключен, Android 8–15 и OEM-прошивки.
- Публичные MQTT брокеры — best-effort без SLA/ACL; они могут быть недоступны в отдельных сетях. Payload MeshPacket шифруется AES-GCM до публикации.
- Для публикации нужны собственный release keystore, секреты подписи и проверка APK/AAB в RuStore Console. CI без секретов создаёт непубликационные unsigned release artifacts.
- RuStore listing находится в `docs/rustore-listing.md`.

## Интернет-мост MQTT и приватность

Интернет-мост остаётся необязательным дополнением к BLE/Wi-Fi Direct и включён в настройках по умолчанию. Он запускается только при валидированном доступе к Интернету, включённом Bridge Mode и разрешающем энергопрофиле. Предпочтительны публичные TLS-брокеры на порту 8883; TCP/1883 не включён по умолчанию и не должен использоваться для конфиденциального обмена.

- Анонимный ID узла — 8 байт в hex, получаемый из публичного ключа устройства Android Keystore; значение сохраняется локально. DataStore сохраняет его для MQTT-идентификации вместе с коротким MQTT Client ID и настройкой Bridge Mode.
- MQTT Client ID имеет 23 символа (volna_ + 17 hex), чтобы не зависеть от расширений длины Client ID, которые публичные MQTT 3.1.1-брокеры не обязаны поддерживать.
- Личные MQTT-топики вычисляются как SHA-256 от ID получателя; закрытые каналы используют HMAC-SHA256 на ключе, полученном из PBKDF2. Хеш/топик скрывает исходное имя или ID от простого просмотра, но не является ACL или доказательством доступа.
- Содержимое Mesh-пакета должно быть зашифровано AES-GCM до публикации. TLS защищает соединение с брокером, но брокер всё равно видит IP-адрес, Client ID, темы подписки/публикации, время и размеры сообщений.
- QoS 1 подтверждает уровень MQTT-брокера, а не доставку или обработку сообщения приложением-получателем. Текущая Paho-конфигурация использует clean session и MemoryPersistence: офлайн-очередь и долговременное восстановление исходящих сообщений после перезапуска не гарантируются.
- Публичные брокеры — best effort без SLA; их доступность и достижимость из конкретной сети не гарантируются. MQTT не является обходом блокировок и не заменяет автономный Mesh.
- Входящие сообщения помечаются транспортом, через который они пришли (BLE, Wi-Fi Direct или Интернет-мост). Это метка непосредственного входящего канала, а не криптографическое доказательство конечной доставки.

Bridge Mode можно отключить в профиле. Это прекращает MQTT-мост, но не отключает локальную связь BLE/Wi-Fi Direct.

## Разрешения и фоновые ограничения

Разрешения запрашиваются отдельно перед включением соответствующей функции. Android 13+ использует NEARBY_WIFI_DEVICES для Wi-Fi Direct; на Android 8–12 применяется разрешение местоположения для discovery. Bluetooth runtime permissions применяются начиная с Android 12. SOS-компас отдельно использует точное местоположение. Микрофон запрашивается отдельно при запуске PTT. Battery optimization и OEM autostart настраиваются самим владельцем устройства через системные экраны.

## Ограничения версии 1.0.0

Bluetooth Classic RFCOMM не входит в текущую реализацию. Coded PHY/Extended Advertising доступны только на совместимых чипсетах и прошивках; TX power и радиодальность не гарантируются. Публичные MQTT-брокеры не дают SLA, broker-side privacy или ACL, а QoS 1 не является подтверждением обработки сообщения конечным приложением. Успешная hosted CI-сборка не заменяет проверку радиоканала, микрофона, динамиков, гарнитур, фоновых ограничений и OEM battery policies.

## Аппаратная тангента и аудиовыход

- Аппаратные клавиши громкости можно использовать как PTT при включённом переключателе в настройках. Это работает, пока Activity находится на переднем плане; в фоне кнопки громкости остаются системной регулировкой громкости.
- Поддерживаемые проводные и Bluetooth-гарнитуры могут передавать медиакнопки через MediaSession фоновой службы. Доставка ACTION_DOWN/ACTION_UP зависит от гарнитуры и прошивки; требуется проверка на реальных устройствах.
- Маршрут звука можно переключать между динамиком и гарнитурой. На Android 12+ приложение запрашивает communication-device routing для доступных устройств, в том числе Bluetooth LE Audio; на Android 8–11 используется совместимый SCO/системный маршрут.
- При активной записи или воспроизведении foreground-служба удерживает ограниченный PARTIAL_WAKE_LOCK, регулярно обновляя timeout только пока AudioRecord/AudioTrack активны. На паузе lock освобождается.
- Для PTT в фоне необходимы RECORD_AUDIO и активная microphone foreground-служба, запущенная из доступного пользователю foreground-состояния. Android может отказать в запуске микрофонной FGS из фона; force-stop и OEM restrictions не обходятся.

## Профили энергопотребления

- **Турбо / Дальнобой** — запрашивает BLE TURBO/Coded PHY + Extended Advertising, low-latency сканирование и включает запрос Интернет-шлюза. Реальный PHY и дальность зависят от аппаратной поддержки.
- **Баланс** — адаптивное сканирование: low-latency при активном экране/PTT и balanced duty-cycle при выключенном экране.
- **Выживание (Эконом)** — доступно вручную и автоматически при заряде строго ниже 20% либо системном ACTION_BATTERY_LOW. MQTT отключается, BLE переходит в ECO/ECONOMY; исходящие пакеты ограничены SOS, входящий Mesh-трафик продолжает приниматься и ретранслироваться. После восстановления заряда возвращается ранее выбранный пользователем профиль.

## Помощник батареи и OEM

На странице профиля доступны стандартный запрос Android на исключение из оптимизации батареи и best-effort переходы на настройки автозапуска Xiaomi/Redmi/POCO и HONOR/Huawei. Для Samsung и остальных устройств показываются инструкции. Имена системных экранов и доступность автозапуска различаются по версиям прошивки; подсказка не означает гарантированное отключение всех ограничений.

## Подписание релиза для RuStore

В репозитории есть шаблон keystore.properties.example. Скопируйте его локально в keystore.properties, укажите путь к release keystore, пароль хранилища, alias и пароль ключа. Файл keystore.properties, приватные keystore-файлы (*.jks, *.keystore, *.p12, *.pfx) игнорируются Git и не должны попадать в commit.

Локальные шаги:

1. Создайте защищённый release keystore и сохраните его резервную копию в безопасном хранилище. Потеря ключа может помешать обновлять опубликованное приложение тем же signing identity.
2. Скопируйте keystore.properties.example как keystore.properties; задайте storeFile, storePassword, keyAlias, keyPassword.
3. Соберите подписанный APK: gradle :app:assembleRelease.
4. Соберите Android App Bundle: gradle :app:bundleRelease.
5. Проверьте APK и AAB локальными Android SDK build-tools (например, через apksigner / bundletool) до загрузки в консоль RuStore.
6. Загрузите APK или AAB в RuStore Console. Для AAB отдельно подготовьте и загрузите сертификат/данные подписи, которые запрашивает консоль RuStore. Следуйте актуальным подсказкам консоли по формату и сертификату.

#### Важное различие подписи APK и AAB

- Для APK keystore, настроенный в Gradle, подписывает сам APK. Сохраняйте один и тот же ключ для всех обновлений этого приложения; смена сертификата может лишить пользователей возможности установить обновление поверх старой версии.
- Для AAB тот же Gradle keystore используется как **upload key** для загружаемого bundle. RuStore отдельно управляет **app signing key**, которым будут подписаны APK, выдаваемые пользователям.
- В RuStore Console откройте страницу подписи приложения и пройдите её текущий мастер: создайте/выберите app signing key, скачайте PEPK и скопируйте сформированную консолью команду экспорта. Экспортируйте приватный app signing key в зашифрованный PEPK-архив и загрузите его в консоль.
- Экспортируйте сертификат upload key (alias из keystore.properties) в PEM и загрузите в соответствующее поле консоли. Затем загрузите подписанный AAB. Используйте команду и encryption key, сформированные именно вашей консолью; не копируйте чужие ключи или примерные значения.
- Сохраните backup обоих приватных ключей и их паролей. Gradle-подпись upload key и отдельная подпись приложения RuStore — разные роли.

Официальные инструкции RuStore: [подписи APK/AAB](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/apk-signature) и [загрузка AAB](https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/new-version-app/upload-aab).

Если keystore.properties отсутствует и переменные окружения не заданы, Gradle оставляет release без release signing configuration; такой артефакт подходит для проверки сборки, но не для публикации. Подписывать production-релиз debug-ключом нельзя.

### Подпись в GitHub Actions

При необходимости добавьте в GitHub Actions Secrets репозитория:

- RELEASE_KEYSTORE_BASE64 — приватный keystore в Base64;
- RELEASE_STORE_PASSWORD;
- RELEASE_KEY_ALIAS;
- RELEASE_KEY_PASSWORD.

Workflow декодирует keystore во временную папку runner и передаёт переменные Gradle. Никогда не храните Base64 keystore или пароли в README, исходном коде, issue или открытом workflow output. Если секреты не заданы, CI собирает непубликационный unsigned release для проверки компиляции.

Выходные пути Gradle:

- APK: app/build/outputs/apk/release/app-release.apk
- AAB: app/build/outputs/bundle/release/app-release.aab

Подробные тексты карточки и заголовки скриншотов: docs/rustore-listing.md.