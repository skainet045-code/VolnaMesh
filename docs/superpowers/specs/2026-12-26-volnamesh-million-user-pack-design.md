# «Пользовательский пакет» ВолнаMesh — дизайн

## Цель
Добавить аппаратное управление рацией, надёжный фоновый приём и воспроизведение, явный выбор аудиовыхода, три профиля питания и OEM battery helper. Подготовить честную карточку RuStore и воспроизводимую процедуру подписанного релиза.

## Архитектурный подход
Сохранить текущие Kotlin/Compose/Hilt/MVVM, BLE/Wi-Fi/MQTT и PTT AudioRecord/AudioTrack. Не заменять аудиодвижок и не переносить сетевые операции в Activity. Входные аппаратные события нормализуются HardwarePttController в SharedFlow; общий PttViewModel хранит настройку/состояние, foreground service подписывается на события и вызывает существующий PttAudioRecorder. MediaSession создаётся в MeshForegroundService, чтобы гарнитура работала без Activity. Для маршрутизации используется AudioManager: на API 31+ setCommunicationDevice, на API 26–30 — SCO/системная маршрутизация. Частичный wake lock удерживается только пока AudioRecord/AudioTrack реально активны.

## Цели
- Volume Up/Down (Activity foreground) и media headset keys (foreground service MediaSession) работают как PTT с press/release semantics; настройка громкости как PTT включена по умолчанию.
- PTT stop проходит через существующий recorder.stop(), поэтому штатный Roger Beep и вибрация сохраняются.
- При активном MeshForegroundService входящие PTT_AUDIO могут воспроизводиться при выключенном экране; PARTIAL_WAKE_LOCK действует только во время реальной передачи/приёма.
- AUTO audio routing предпочитает доступную Bluetooth (включая BLE headset)/проводную гарнитуру, иначе выбирает встроенный громкий динамик. Пользователь может принудительно выбрать динамик или гарнитуру.
- TURBO: BLE TURBO advertising + low-latency scanning + internet bridge requested. BALANCED: адаптивное сканирование и текущая настройка bridge. SURVIVAL: при выборе вручную или автоматическом low battery <20% / системном ACTION_BATTERY_LOW — BLE ECO + ECONOMY scan, effective MQTT off, outbound PTT disabled, incoming receive and SOS remain available.
- Battery helper открывает стандартный Android battery optimization prompt только по действию пользователя и даёт OEM-подсказку/попытку открыть настройки автозапуска.
- RuStore copy соответствует ограничениям каталога и не выдаёт ориентир радиодальности за гарантию.
- Подписанные APK/AAB доступны при локально заданном keystore; секреты не попадают в git.

## Ограничения и честные ожидания
- Volume keys можно перехватить только когда Activity на переднем плане; в фоне они остаются системной регулировкой громкости.
- Bluetooth/проводные гарнитуры различаются по OEM; MediaSession delivery и release events надо проверить физическими гарнитурами.
- Android 14+ ограничивает запуск microphone foreground service из фона. Mic FGS поднимается из Activity при наличии RECORD_AUDIO и активном Mesh UI; отказ в разрешении означает, что background PTT недоступен.
- Android/OEM может ограничить фоновые сканирование, микрофон и autostart. Приложение не может гарантировать обход Doze, force-stop или OEM power managers.
- ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS требует явного согласия пользователя и допустим только для функций, которые реально нуждаются в постоянной работе. Даже allowlist не отменяет все OEM ограничения.
- AudioManager route выбор — запрос к ОС; доступность/название маршрута зависит от гарнитуры, Android и firmware.
- «100–250 м напрямую» и «километры через Mesh» указываются только как негарантированные ориентиры: реальная дальность зависит от устройств, антенн, рельефа, стен, помех и плотности ретрансляторов.
- Текущий Mesh routing и публичный MQTT остаются best-effort. Public broker видит сетевые метаданные; payload MeshPacket шифруется до публикации.
- CI не может доказать работу микрофона, динамика, Bluetooth, кнопок, экрана выключенного устройства и OEM autostart.

## Альтернативы и выбор
1. Обрабатывать все клавиши в Activity — просто, но не работает при выключенном экране; поэтому Activity отвечает только за volume keys, а MediaSession в foreground service — за гарнитуру.
2. Переписать аудиодвижок на Media3/Telecom — увеличит риск и не нужен для существующего PTT; выбран текущий recorder/player + platform MediaSession.
3. Включать wake lock постоянно — ухудшает батарею; выбран короткий wake lock, связанный с потоками реального захвата/воспроизведения.
4. Делать OEM autostart как «гарантированную» кнопку — небезопасно и зависит от производителя; выбран best-effort launch + понятная ручная инструкция.

## UI
- Рация: компактная кнопка маршрута «Динамик / Гарнитура» и статус фактического выбранного выхода.
- Быстрая панель профилей: «Турбо», «Баланс», «Выживание» с отдельной пометкой, когда Survival включён автоматически из-за батареи.
- Профиль/Настройки: switch аппаратной тангенты по громкости (по умолчанию включён), маршрут звука, battery helper с подсказкой Xiaomi/Redmi/POCO, Samsung и HONOR/Huawei.

## Критерии приёмки
- Unit tests: key down/repeat/up matching, mismatched key release, power profile policy (<20%, system low, manual Survival), route selection priority.
- GitHub Actions: unit tests, lint, debug + release APK и при наличии signing secrets подписанный release.
- Code review: permission guards, service cleanup, wake lock timeout/release, no MIC capture without runtime grant, no clear-text location/audio.
- Physical: volume keys, wired headset, BT Classic and BLE Audio (if available), screen-off incoming speech, no missed release/stranded AudioRecord, speaker route, low battery auto transition, OEM settings availability.