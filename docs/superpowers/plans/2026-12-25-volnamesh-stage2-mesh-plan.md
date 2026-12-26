# План реализации этапа 2 — Mesh-протокол

Ветка: `stage-2-mesh-protocol`
База: `stage-1-extended-onboarding`

## Реализовано в первой итерации

- [x] MeshPacket с валидацией идентификаторов, канала, TTL и размера.
- [x] Версионированный бинарный MeshPacketCodec.
- [x] AES-GCM payload cipher с nonce 96 bit и tag 128 bit.
- [x] Аутентификация неизменяемых полей заголовка через AAD.
- [x] Потокобезопасный bounded LRU deduplicator.
- [x] Fragmenter с CRC32 и bounded reassembler.
- [x] Unit-тесты round-trip, повреждения, TTL, LRU, фрагментации и криптографии.

## Оставшиеся проверки этапа

- [ ] Запустить GitHub Actions: unit tests, lint, debug/release APK.
- [ ] Исправить ошибки сборки/линта, если появятся.
- [ ] Добавить тесты границ и fuzz-подобные malformed packet cases.
- [ ] Провести ревью replay policy и ключевого управления до этапов 3/6.
- [ ] Обновить общую документацию проекта после успешного CI.

## Границы этапа

Никакого BLE/Wi-Fi Direct/RFCOMM кода, UI рации, аудио или Room на этом этапе. Транспорт будет подключать готовые protocol APIs на этапе 3.
