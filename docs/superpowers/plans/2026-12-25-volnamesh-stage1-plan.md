# ВолнаMesh Stage 1 Implementation Plan

> For agentic workers: implement the plan task-by-task with TDD. Steps use checkbox syntax for tracking.

**Goal:** Укрепить первый этап проекта: Hilt + MVVM, доступный onboarding разрешений, настройки энергосбережения, FGS основу, Manifest и CI-проверки.

**Architecture:** Сохранить существующий Compose-проект, отделить экран onboarding и policy разрешений от Activity, внедрить ViewModel через Hilt. Foreground service на этом этапе отвечает за lifecycle и notification; реальные Mesh transports остаются на этапе 3.

**Tech Stack:** Kotlin 2.2.21, AGP 8.13.2, Gradle 8.13, Compose Material 3, Hilt 2.57.2 + KAPT, Android SDK 35, minSdk 26, JDK 17.

**Spec:** docs/superpowers/specs/2026-12-25-volnamesh-stage1-design.md

## Global Constraints

- Сохранять compileSdk/targetSdk 35, minSdk 26 и Java 17.
- Не реализовывать Mesh-протокол, BLE/Wi-Fi/RFCOMM транспорт, аудио, Room или APK-sharing в этапе 1.
- Запрашивать разрешения по отдельным функциям, не при запуске приложения.
- Не заявлять, что BLE ScanFilter гарантирует обход всех OEM/Android ограничений фонового сканирования.
- Не запрашивать REQUEST_IGNORE_BATTERY_OPTIMIZATIONS автоматически.
- Не использовать внешние серверы; INTERNET permission нужен только для локальных сокетов Wi-Fi Direct.

## Review Focus

- API 26–30: legacy Bluetooth + fine location for BLE discovery, location for Wi-Fi Direct.
- API 31–32: Nearby Devices Bluetooth permissions and fine location for Wi-Fi Direct.
- API 33–35: NEARBY_WIFI_DEVICES and POST_NOTIFICATIONS, while location remains on-demand for SOS compass.
- Android 14+: foreground-service type permissions and microphone while-in-use start restriction.
- OEM settings intents may be absent or differ; all launches must have a safe fallback.

---

### Task 1: DI and MVVM foundation

**Files:**
- Modify: build.gradle.kts
- Modify: app/build.gradle.kts
- Modify: app/src/main/java/com/volnamesh/app/VolnaMeshApp.kt
- Modify: app/src/main/java/com/volnamesh/app/MainActivity.kt
- Create: app/src/main/java/com/volnamesh/app/presentation/onboarding/OnboardingViewModel.kt

**Interfaces:**
- OnboardingViewModel.uiState: StateFlow<OnboardingUiState>
- OnboardingViewModel.updatePermissionStates(Map<PermissionFeature, Boolean>)

- [ ] Add Hilt Android plugin/runtime/compiler dependencies using Hilt 2.57.2 + KAPT.
- [ ] Annotate Application and Activity for Hilt.
- [ ] Add Hilt ViewModel and collect its StateFlow in Compose.

### Task 2: Permission policy and automated tests

**Files:**
- Create: app/src/main/java/com/volnamesh/app/presentation/onboarding/OnboardingPermissionPolicy.kt
- Create: app/src/test/java/com/volnamesh/app/presentation/onboarding/OnboardingPermissionPolicyTest.kt

**Interfaces:**
- PermissionFeature enum: BLUETOOTH, WIFI_DIRECT, SOS_COMPASS, MICROPHONE, NOTIFICATIONS.
- OnboardingPermissionPolicy.permissionsFor(feature, sdkInt): List<String>

- [ ] Write tests for API 26, 30, 31, 32, 33 and 35 permission mapping.
- [ ] Verify expected BLE, Wi-Fi Direct, SOS, microphone and notification permissions.

### Task 3: Tactical Compose onboarding and battery guidance

**Files:**
- Create: app/src/main/java/com/volnamesh/app/presentation/onboarding/PermissionOnboardingScreen.kt
- Modify: app/src/main/java/com/volnamesh/app/presentation/theme/Color.kt
- Modify: app/src/main/java/com/volnamesh/app/presentation/theme/Theme.kt
- Modify: app/src/main/java/com/volnamesh/app/MainActivity.kt

- [ ] Replace the light palette with a fixed, high-contrast dark Material 3 palette.
- [ ] Build separate permission cards and accessible buttons (minimum 48dp target).
- [ ] Add battery optimization settings, app-details fallback and OEM autostart guidance.
- [ ] Refresh permission state on Activity resume.

### Task 4: Foreground-service foundation and Manifest

**Files:**
- Modify: app/src/main/AndroidManifest.xml
- Create: app/src/main/java/com/volnamesh/app/service/MeshForegroundService.kt
- Create: app/src/main/res/drawable/ic_notification_wave.xml

- [ ] Declare classic Bluetooth, BLE, Wi-Fi Direct/local-socket, location, microphone, notification and foreground-service permissions.
- [ ] Declare service types connectedDevice|microphone.
- [ ] Implement a real notification channel, ongoing notification, stop action and safe permission checks.
- [ ] Do not add transport or audio streaming implementation in this task.

### Task 5: Project docs and CI validation

**Files:**
- Modify: README.md
- Modify: ARCHITECTURE.md
- Keep: .github/workflows/android.yml

- [ ] Record the six-stage roadmap including RFCOMM fallback and offline APK sharing.
- [ ] Explain the local-socket use of INTERNET permission and Android/OEM background limitations.
- [ ] Run unit tests, lint, debug APK and release APK in GitHub Actions.
- [ ] Confirm APK artifact exists before reporting build success.
