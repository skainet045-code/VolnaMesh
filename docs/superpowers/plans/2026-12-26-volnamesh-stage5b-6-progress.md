# ВолнаMesh — этап 5B / 6: прогресс интеграции

## Выполнено в ветке stage-5a-ptt-radar-ui

- Добавлены Room `VolnaDatabase`, `ChatMessageDao`, `ChatMessageEntity`.
- История хранит бинарные зашифрованные MeshPacket; открытый текст сообщений не сохраняется.
- ChatViewModel отправляет и принимает TEXT через MeshPacketEncryption и HybridTransportManager.
- Экран чатов содержит общий канал, список известных личных диалогов и ввод текста.
- Подключена запись VOICE_NOTE через PttAudioRecorder; воспроизведение кадров остаётся на PttAudioPlayer.
- Добавлены ProfileViewModel/ProfileScreen: позывной через LocalProfileStore, node ID через NodeIdentityStore.
- Добавлен ApkSharer: копия установленного base APK передаётся через Android Sharesheet и FileProvider с узким cache path.
- Добавлен LocalApkHttpServer: APK скачивается по локальному HTTP URL в одной Wi-Fi сети; QR генерируется ZXing.
- Добавлен VolnaMainHost с четырьмя вкладками; MainActivity соединяет onboarding и основную навигацию.
- Release minification включена, ProGuard/R8 rules добавлены.
- README.md и ARCHITECTURE.md обновлены.

## Ограничения, которые не следует скрывать

- Личный чат требует, чтобы собеседник был известен по node ID; обнаружение контактов/приглашение и удобное создание нового диалога ещё нужно закончить.
- Transport API пока не отдаёт per-packet ingress/hop/RSSI metadata, поэтому UI сообщает, что маршрут не подтверждён.
- Запись voice note подключена, но отдельные message cards, предпрослушивание и волновая форма в истории ещё не завершены.
- Room хранит chat packets, но не является persistent replay cache для всех Mesh пакетов.
- Передача через локальный HTTP сервер не шифруется; использовать только в доверенной Wi-Fi сети. QR доступен только при определённом локальном IP.
- Android Sharesheet передаёт base APK. Устройства, установленные из split APK/App Bundle, могут требовать передачи всех split APK; универсальная установка на всех OEM не гарантируется.
- Release signing, секреты подписи и публикация в RuStore не настроены.
- Физические тесты BLE/Wi-Fi/PTT/GPS/QR/установки APK ещё не проводились.

## CI

GitHub Actions запущен на нескольких последовательных commit из-за обновлений файлов. Первоначальный Room run завершился ошибкой отсутствующих зависимостей Room/ZXing; зависимости добавлены в app/build.gradle.kts. Требуется подтвердить зелёный run на текущем HEAD и исправить любые последующие compile/lint/minified build ошибки до закрытия PR.

## Следующая работа

1. Дождаться CI на последнем commit и устранить ошибки сборки.
2. Добавить тесты сериализации/дедупликации истории и профиля, проверить Room migration strategy.
3. Завершить UX личных контактов и voice-note message cards/playback preview.
4. Проверить R8 minified release APK и manifest/provider на API 26–35.
5. Подготовить RuStore release checklist и signing через защищённые GitHub secrets только после явного согласования владельца.
6. Провести аппаратную проверку минимум на двух Android устройствах.

PR #4 остаётся draft; main не изменён. Не отмечать все этапы production-ready до завершения перечисленных проверок.
