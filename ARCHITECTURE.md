# Архитектура ВолнаMesh

Проект использует **Clean Architecture + MVVM**. Слои разделены так, чтобы экраны не зависели от сетевых реализаций, а транспортные ошибки не проникали в UI.

## Модули и пакеты

- **presentation** — Compose UI, Material 3 theme, navigation, ViewModel и UI-state.
- **domain** — сущности Mesh, интерфейсы репозиториев и use cases; не должен зависеть от Android UI или транспорта.
- **data** — реализации репозиториев, Room, транспортные источники и преобразование DTO.
- **core** — общие типы, диспетчеры Coroutines, обработка ошибок, криптографические и платформенные абстракции.
- **service** — Android Foreground Service и пользовательски видимый lifecycle долгоживущей связи.
- **di** — Hilt modules и сборка графа зависимостей.

## Транспортная архитектура

Единый интерфейс транспортного слоя позволит использовать несколько каналов:

1. **BLE** — discovery и небольшие управляющие/текстовые Mesh-пакеты. В этапе 3 используется устойчивый фильтр по UUID сервиса приложения, а GATT-очереди сериализуются с защитой от конкурентного доступа.
2. **Wi-Fi Direct** — основной кандидат на высокоскоростной канал для голоса и больших полезных нагрузок. Передача выполняется по локальным сокетам.
3. **Bluetooth Classic RFCOMM** — fallback для случаев, когда Wi-Fi Direct недоступен или нестабилен.
4. **Internet MQTT (optional)** — best-effort bridge через публичные TLS-брокеры без аккаунта. Пакеты шифруются AES-GCM до публикации; topic закрытого канала выводится из ключевого материала. Публичный брокер не является доверенной инфраструктурой или механизмом авторизации; открытые каналы не конфиденциальны, а IP/время/размер трафика остаются метаданными. Его доступность зависит от аппаратной реализации и политики Android.

Mesh-маршрутизация, идентификаторы пакетов, TTL, повторные передачи и дедупликация относятся к отдельному протокольному слою и не должны зависеть от того, какой транспорт доставил пакет. Один HybridTransportManager использует общий MeshRouter для всех входящих путей; bridge policy запрещает MQTT-петли и отключает интернет-шлюз при заряде 15% или ниже.

## Фоновая работа

`MeshForegroundService` в этапе 1 реализует основу foreground lifecycle: notification channel, постоянное уведомление, stop action и проверку разрешения микрофона при запросе microphone-типа. Служба декларирует `connectedDevice|microphone`; на этапе 1 фактическая BLE/Wi-Fi работа не запускается. Транспорт и peer count появятся в этапе 3, захват/воспроизведение аудио — в этапе 4.

На Android 14+ типы Foreground Service и соответствующие разрешения должны быть объявлены в Manifest. Microphone FGS требует выданного `RECORD_AUDIO` и должен активироваться из видимого пользовательского контекста; фоновые исключения ОС нельзя считать гарантией.

## Офлайн-сеть и разрешения

Manifest включает `INTERNET` для локальных Wi-Fi Direct сокетов. Это нормальное Android-разрешение для сетевого сокета и не подразумевает облачное API, сервер или доступ к интернету. Будущему сетевому коду запрещено добавлять зависимость от удалённой серверной инфраструктуры.

- API 26–30: legacy Bluetooth + location для BLE scan; location для Wi-Fi Direct.
- API 31–32: `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`; location для Wi-Fi Direct.
- API 33–35: Bluetooth runtime permissions, `NEARBY_WIFI_DEVICES`, `POST_NOTIFICATIONS`; точное местоположение SOS-компаса запрашивается отдельно.
- Микрофон запрашивается отдельно при включении PTT.
- Battery optimization settings и OEM autostart подсказки доступны как добровольные настройки пользователя; приложение не пытается автоматически менять их или подавлять системные ограничения.

## Шесть этапов реализации

1. **Основа Android** — Gradle, Manifest, Android 8–15 permissions, Hilt/MVVM, onboarding, tactical dark theme, battery/OEM guidance, foreground-service foundation и GitHub Actions.
2. **Ядро Mesh** — компактный бинарный MeshPacket, serializer, PacketFragmenter + CRC32, дедупликация, TTL relay, AES-GCM.
3. **Гибридный транспорт** — BLE ScanFilter/Advertising/GATT, Wi-Fi Direct, Bluetooth Classic RFCOMM fallback и полная реализация MeshForegroundService.
4. **Аудиодвижок** — PttAudioRecorder/PttAudioPlayer, AudioRecord/AudioTrack, noise suppression, echo cancellation, Roger Beep.
5. **Рация и навигация** — PTT UI, каналы 1–99/закрытый канал, radar, SOS compass и офлайн-передача APK.
6. **Mesh-чат и релиз** — Room, личные/общие чаты, голосовые сообщения, hardening, R8/ProGuard и RuStore release.

## Статус интеграции

Реализация этапов 3–4 находится в ветке `stage-3-4-hybrid-ptt`. Код адаптеров и аудиотракта добавлен; окончательное завершение этапов зависит от успешного GitHub Actions (unit tests, lint, debug/release APK) и последующего испытания на реальных Android-устройствах. Возможности BLE Coded PHY, Extended Advertising, Wi-Fi Direct, аппаратных аудиоэффектов и фонового режима зависят от конкретного устройства и версии Android.

## Ограничения

BLE ScanFilter повышает адресность сканирования, но не отменяет Android/OEM ограничения частоты фонового сканирования, энергосбережения, выключенного Bluetooth или принудительной остановки приложения. RSSI не является точным измерением дистанции, а P2P-дальность/скорость зависят от условий радиоканала.
