# Android app

Native Kotlin, Android 8.0 (API 26) and newer. One app for every role: after sign-in every
student sees their class, this week's lectures and check-in; the class rep and assistant
reps also see the screens to set up the class, courses and timetable and to run sessions.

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

## End-to-end test against a running backend (optional)

`app/src/test/.../e2e/EndToEndTest.kt` runs the app's own network, signing and offline-sync
code against a real local backend. It signs people in by reading the one-time codes from
the server's log, so the backend must run with development settings (console mailer) and
its output must go to a file. It issues a rep code for class AAA/2026 by running
`backend/scripts/rep_codes.py` itself, so `ATTENDANZ_DATABASE_URL` must name the same
database the server uses (as it does when both read `backend/.env`). A rep claims the
class, creates a course, adds a carry-over student, adds a lecture for today and starts
the session from it (an unscheduled session near midnight, Lagos time). It takes about 40
seconds and is skipped unless you pass all three properties:

```bash
cd backend
ATTENDANZ_ENV=development uv run uvicorn attendanz.main:app --port 8765 > /tmp/uvicorn.log 2>&1 &
cd ../android
./gradlew :app:testDebugUnitTest --tests '*EndToEndTest' \
    -Pattendanz.e2e.url=http://127.0.0.1:8765/ -Pattendanz.e2e.log=/tmp/uvicorn.log \
    -Pattendanz.e2e.backend=$PWD/../backend
```

It leaves its made-up accounts and class AAA/2026 in that database: use a development
database, never the pilot's.

It does not touch Bluetooth, the Keystore or the fingerprint prompt (a software key stands
in, so the server flags the phone `device_attestation_missing`). Those need real phones:
see `docs/manual-tests/`.
