# ВолнаMesh

Офлайн Mesh-рация и чат для Android. Обмен сообщениями и голосом между устройствами без мобильного интернета и центрального сервера.

## Технологии
- Kotlin, Coroutines, StateFlow
- Jetpack Compose Material 3
- Clean Architecture + MVVM
- BLE Advertising / Scanning и GATT
- Wi-Fi Direct
- Foreground Service
- Room, AES-GCM

## Требования
- Android 8.0+ (minSdk 26)
- Android SDK 35
- JDK 17

## План разработки
1. Базовая структура проекта, разрешения и CI
2. Mesh-протокол, фрагментация, relay, дедупликация и шифрование
3. BLE, Wi-Fi Direct и фоновый Mesh-сервис
4. Push-to-talk и аудиотракт
5. Рация, радар и SOS-компас
6. Mesh-чат, локальная история и подготовка RuStore-релиза

Проект развивается поэтапно. Текущий статус и ограничения фиксируются в README и GitHub Actions.

Статус этапа 1: базовый Android-проект и CI workflow добавлены; проверка сборки выполняется через GitHub Actions.
