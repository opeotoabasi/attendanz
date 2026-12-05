# Android app

Native Kotlin, Android 8.0 (API 26) and newer. One app for every role: after sign-in it
shows the student screens or the lecturer / class-rep screens.

| Module | What it holds | Tested by |
|---|---|---|
| `:core` | Plain Kotlin, no Android: tokens, the Bluetooth advert, the signed check-in bytes, the check-in and offline-sync logic behind interfaces | JVM unit tests, including the shared vectors in `docs/test-vectors/` |
| `:app` | Screens (Jetpack Compose), Bluetooth, Keystore + BiometricPrompt, network, offline queue | Lint and a build here; **hardware behaviour only on real phones** (`docs/manual-tests/`) |

Libraries (approved in the Phase 2 plan): Compose + Material 3, Retrofit + OkHttp +
kotlinx.serialization, Room, WorkManager, DataStore, androidx.biometric. No dependency
injection framework: `AppContainer` wires things by hand. Versions live in
`gradle/libs.versions.toml`.

## Build

Needs a JDK 17+ (Android Studio's bundled one works) and the Android SDK with platform
37.2. Open `android/` in Android Studio, or:

```bash
cd android
export JAVA_HOME=/snap/android-studio/current/jbr   # or your Android Studio's jbr
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`.

## Talking to the backend during development

The debug app calls `http://127.0.0.1:8000/`, the phone's own loopback address. Forward it
over USB to the laptop running the backend:

```bash
adb reverse tcp:8000 tcp:8000          # once per phone, after plugging it in
cd backend && uv run uvicorn attendanz.main:app --port 8000
```

Nothing travels unencrypted beyond the USB cable. Release builds allow HTTPS only. To use
another address, set `attendanz.apiBaseUrl.debug` in `~/.gradle/gradle.properties`.
