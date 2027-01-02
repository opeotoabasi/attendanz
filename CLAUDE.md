# Proximity Attendance Platform (working name)

## What we are building
A phone-only attendance app for university lectures. At every check-in it proves two things:
1. **Right place:** the student's phone was in the lecture room.
2. **Right person:** the enrolled student was holding that phone.

No beacons, card readers or other hardware. Everything runs on phones plus a backend.

Users: student, lecturer, class rep (reviews selfies), admin.

## Core flow
1. Student registers once: matric number, school email, one bound phone, face photo checked against their student ID.
2. Lecturer starts a session (course + strictness tier). The server gives their app a session secret, and their phone broadcasts a rotating Bluetooth (BLE) token.
3. Student app hears the token. The student unlocks with fingerprint or face unlock. A hardware-backed device key signs the check-in. It is sent to the server, or queued offline and synced later.
4. Server verifies token freshness, device binding and signature, then gives a confidence score.
5. High-stakes tiers add a liveness selfie (captured at check-in, uploaded later). Doubtful check-ins go to a review queue (class rep swipes match / no match / unsure, lecturer audits a sample).

## Strictness tiers (lecturer picks per session)
- Open (default since 2026-12-13, ADR 0024): BLE or sound token, signed by the bound phone, no biometric.
- Lecture: BLE token + device biometric.
- Tutorial: same, plus liveness selfie on a random sample. (No longer offered in the app since 2026-12-13, owner's choice; the server still accepts it.)
- Test or graded: two room signals (BLE + audio token) + liveness selfie, reviewed.

## Decisions already made (do not reverse without asking)
- We use a backend. Phones only, no hardware.
- GPS is an optional sanity check, never the only proof. No peer vouching. No WiFi-based verification.
- BLE relay for big halls is an optional per-session lecturer setting, off by default. Relayed check-ins are marked and score lower.
- Audio token is the fallback when BLE bleeds into neighbouring rooms. Live in-app QR is the last-resort fallback.
- Never hard-reject on a machine score. Low confidence goes to human review.
- Phones without a fingerprint sensor use the liveness selfie as the second factor. Never a PIN or pattern.
- The check-in signing key must be invalidated when the phone's biometric set changes, forcing re-verification with a selfie against the enrolled photo.

## Token scheme
token = truncate(HMAC-SHA256(session_secret, session_id || floor(unix_time / WINDOW))), WINDOW = 15 s, server accepts +/- 1 window. The session secret goes only from the server to the authenticated lecturer app over TLS, never to students.

## Check-in payload (signed by the device key)
short_id (from the advert; the server finds the session from short_id + window), token, window, device_id, client_timestamp, signals (ble, audio, qr, optional gps), queued (offline flag), nonce. Server rejects reused nonces. BLE advert v2 = version | short_id | window low 16 bits | token, as Manufacturer Specific Data. Exact bytes: docs/token-spec.md (v2), with test vectors in docs/test-vectors/.

## Core data model
users, devices (one active per student), courses, sessions, checkins (signal flags, score, status), reviews. Store a face template or match result, not raw photos. Raw selfies live in short-lived encrypted storage and are deleted after review.

## Stack (confirmed 2026-12-03)
- Android first, native Kotlin: BLE advertising and scanning, BiometricPrompt + Keystore, Play Integrity. iOS later.
- Backend: Python 3.12 + FastAPI + PostgreSQL 16, REST/JSON. SQLAlchemy 2.0, Alembic, Pydantic v2, psycopg 3, PyJWT, `cryptography`. Tooling: uv, pytest, ruff, mypy strict. See docs/adr/0001.
- Repo layout: /backend, /android, /docs. Private GitHub repo with Actions CI.

## Decisions made 2026-12-03 (details in docs/adr/)
- Sign-in: one-time code to the school email. Matric number is derived from the student email, never typed. Staff recognised by staff email domain. (0002)
  - Updated 2026-12-05: OAU format `<name part>.eeg2025045@student.oauife.edu.ng` → matric `EEG/2025/045` (department code always 3 letters). The name part is not checked; its last word is the suggested display name, which the student can change. Staff sign-in is off for now (no staff domain configured).
- Students never start sessions. A rep's own check-in always goes to review; a rep never reviews their own. (0003; the lecturer parts are replaced by 0013)
  - Updated 2026-12-12: whoever starts a session is marked present automatically. Other reps' and assistants' check-ins still go to review. (0023)
- Rejected outright (logged, not attendance): bad signature, reused nonce, malformed payload, not enrolled. Sent to review: stale token, wrong device, device pending re-verification. (0004)
- New device binding is `pending_reverification`; its check-ins go to review until Phase 4 selfie re-verification exists. (0005)
- Key attestation stored in Phase 1, verified in Phase 2. (0006)
- IP address and user agent stored on check-ins, deleted after 90 days. (0007)
- Offline check-ins accepted only within 24 h of session end, marked and scored lower. (0008)
- Personal data and retention are listed in docs/data-inventory.md. Update it with any change.

## Decisions made in Phase 2 (2026-12-03 to 05, details in docs/adr/)
- Android: Kotlin, Jetpack Compose + Material 3, Retrofit + OkHttp + kotlinx.serialization, Room, WorkManager, DataStore, androidx.biometric. No DI framework (`AppContainer`). minSdk 26, compileSdk 37.2. Modules: `:core` (plain Kotlin, testable logic) and `:app`. App ID `ng.com.attendanz.app` (decided 2027-01-02, ADR 0039; the test builds add `.debug`); the Kotlin packages stay `dev.attendanz.app`.
- Advert v2 carries the window's low 16 bits; check-ins name the session by short_id, and the server finds it among the student's courses. (0009)
- Phones without a strong biometric get a key with no unlock (weak face prompt if available, never PIN or pattern) and every check-in goes to review. (0010)
- Key attestation verified on the server against Google's roots with a per-student challenge; problems become device trust flags that send check-ins to review, never a refused binding. Revocation list and Play Integrity wait for Phase 5. (0011)
- `GET /sessions/running` lets lecturers and reps resume or end a session from any phone.
- Offline check-ins with no flags may be accepted (score 80).
- Sign-in codes go out through Brevo over SMTP (0012). Needs a project domain with SPF/DKIM before the pilot.
- Classes (2026-12-05, ADR 0013): class → courses → lectures. A class is department + entry year from the email (EEG 2025); members join automatically. The admin issues one-time rep codes with `backend/scripts/rep_codes.py`; the rep appoints assistant reps (same powers except appointing). Courses: all class members by default, minus electives, plus carry-overs by email. No lecturers for now.
- Timetable (ADR 0014): semester dates + weekly slots per course become stored lectures (WAT). Edits change future lectures only and keep cancellations. Sessions start from a lecture (15 min early until its end) or unscheduled at any time.
- Refresh tokens: an old token works for 60 s after a swap if the new one was never used (lost reply on a weak network).
- Offline roadmap (2026-12-05): now, a student waits at most 8 s for the server, then the check-in is saved and sent later. Phase 3: lecturers/reps can start a session with no internet from session details downloaded in advance. After the two-phone tests: decide on Bluetooth receipts (the student's phone hands its check-in to the session phone). 24 h offline limit and offline scoring unchanged.

## Decisions for Phase 3 (2026-12-06, details in docs/adr/)
- Token spec v3: one token per signal (Bluetooth unchanged, sound 6 bytes, QR); a check-in carries a proof per signal, and only proven signals count. (0015)
- Tiers: Lecture and Tutorial need one proven signal (Tutorial's selfie sample waits for Phase 4); Test needs proven Bluetooth and sound. Score: 100 for Bluetooth or sound, 60 for QR only (so review), −20 offline; accepted only with no flags and ≥ 70. (0015)
- Sound token: our own modem in `:core` (near-ultrasound 17–18.5 kHz and 5 s frames since the 2026-12-08 range fix, audible setting as fallback, Reed–Solomon), no native code. (0016)
- QR: ZXing core + CameraX; Show QR on the rep's phone, Scan QR for students. (0017)
- Offline start: planned lectures in the next 24 h are prepared on the server and downloaded by reps' phones; unscheduled sessions need the internet. An offline start is always Open tier (was Lecture until ADR 0024). Prepared sessions are retired (not deleted) when the timetable changes, a lecture is cancelled or an assistant is removed. BLE relay stays out of Phase 3. (0018)
- Microphone and camera only during check-in, nothing kept; consent asked again for the new text. (0019)

## Decisions for Phase 4 (2026-12-08, details in docs/adr/0020)
- Attendance register and CSV export, brought forward from Phase 5.
- People compare faces; no automatic face matching and no liveness software: the app asks for a random gesture. Wherever this file says "liveness selfie", read "selfie with a gesture, reviewed by a person".
- The enrolment photo is kept (encrypted), approved by the rep; no student ID photo. This replaces "store a face template, not raw photos".
- Selfie: every Test, a fifth of Tutorials, new phones until re-verified, phones without a fingerprint key. Its hash is signed. Deleted on review or after 7 days.
- Review by rep and assistants, never one's own: match / no match / unsure.
- Printed attendance registers as PDF (2026-12-10, ADR 0021): made on request by the server with ReportLab and Noto Sans, never stored; the rep types the department's full name once.
- The local test server uses the PostgreSQL already on this laptop (moved 2026-12-08 with a script kept outside the repo).

## Interface (2026-12-12, second redesign the same day)
- The owner's second design: paper, ink black and one orange; Bricolage Grotesque for titles, IBM Plex Sans for text, IBM Plex Mono for facts (bundled, SIL OFL, licences in `android/licenses/`). Tokens and components in `android/.../ui/Theme.kt`. Every status is colour + glyph + word. Button labels never wrap: they shrink to 13sp at most.
- Black floating island with three tabs: Today, History, Me (reps: Today, Class, Me), and the rep's round orange Find/Live button beside it. The rep's main button on Today is Start attendance (2026-12-13).
- Tabs change by swiping or tapping; the island's highlight follows the finger. Logo: the radar's ring open at one corner, an orange square, and a student found in the gap (`LogoMark`, `ic_launcher_foreground`, `ic_notice`, and the email's `backend/scripts/email_logo.sh`: change together).
- Phones get the `pilot` build (`:app:assemblePilot`): the debug app but not debuggable, so it runs smoothly. Heavy work (sound) never runs on the main thread.
- Check in listens for Bluetooth and sound together, on its own page with a radar; the result floods the screen. The radar shows no distance or direction: phones cannot measure them.
- Rep's live screen: each arrival pops up on the radar as a circle with the first name and flies into the count. It asks `GET /sessions/{id}/arrivals` every 3 s (newest only, to spare data).
- Opening radar (finds students, ticks them; skipped when opened from a notice). Screens clear the status bar and camera with `topClearance()`.
- Timed sessions (ADR 0022): the rep turns a dial, 1 to 60 minutes, default 5; countdown on both sides; "+5 min". Late check-ins go to review.
- Notices when a class opens, with a Check in button (ADR 0022): Firebase Cloud Messaging, opt-in. Off until the owner makes a Firebase project (`google-services.json` in `android/app/`, `ATTENDANZ_FCM_CREDENTIALS_FILE` on the server).
- In the design but not built, awaiting the owner: "two check-ins from the same phone", sharing a receipt.
- Screenshot tests (test-only, Robolectric + Roborazzi): `./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest' -Proborazzi.test.record=true` writes `app/build/screenshots`.

## Decisions made 2026-12-13
- Rep and assistants can mark a student present by hand (never themselves), with a reason; recorded, shown to the student, undoable (ADR 0025). Since 2027-01-02 also from the live screen's Who's missing list, with the reasons "iPhone user" and "No reason" added; who marked is always kept (ADR 0041).
- Students with no school email can sign up (name, typed matric, any email, photo); the rep or an assistant approves once; refused or undecided after 30 days is deleted (ADR 0027).
- Anyone in a class with no rep can declare themselves rep (no confirmation, owner's choice); the rep shares an invite link; admin removes false reps with `rep_codes.py remove` (ADR 0028).
- Domain: attendanz.com.ng (WhoGoHost), DNS on Cloudflare. The test server is https://api.attendanz.com.ng, a named Cloudflare tunnel to the laptop (config in ~/.local/share/attendanz-dev/tunnel.yml, started by start.sh).

## Register order and past classes (2027-01-02, ADR 0037)
- The register, CSV and printed sheets can be ordered by matric number (default) or by name; one choice in the app covers the list and everything saved from it.
- A rep or assistant can add a class taken on paper before Attendanz: date, time, length, and the students present (pasted matric numbers and/or ticked). Each is marked by hand with the reason "Taken before Attendanz", visible to the student, undoable as a whole.
- Public privacy page at `/privacy` (ADR 0038), for the Play Store and for students; its contact address is `ATTENDANZ_PRIVACY_CONTACT`. It promises deletion on request, but there is no tool or in-app way to delete an account yet.
- The class rep's own enrolment photo is trusted, approved when sent; assistants' still need someone else. A student can see their own photo on Me (ADR 0040).
- Not built yet, waiting on the owner: Google sign-in (needs a Google Cloud client ID and a check that school accounts are Google accounts), and a web page for iPhone students.

## Screens (2026-12-13, owner's choices)
- Settings (from Me): appearance (follow phone, light, dark), privacy and data, about and help.
- Course set-up has the weekly timetable (Monday to Friday) and students only. Cancelling a lecture and adding a one-off lecture were removed from the app; a one-off is started as a session not on the timetable.
- The two sound kinds show only after the info button next to Sound.
- The sign-in email has a "Use this code" button to a page that copies the code or signs in the phone that asked for it (ADR 0029).
- A dialog asks to turn Bluetooth on whenever it is needed and off: checking in, a class open and not checked in, a rep starting or running attendance.

## Payments (2026-12-14, owner's choices, ADR 0030)
- Free for three months per account; then ₦300 for 6 months or ₦500 a year through Novac (their checkout page shown inside the app, keys only on the server). Attendanz pays the fee. Reps, assistants and staff are free.
- Unpaid after the free months: the student's own check-ins are refused (`not_paid`); the rep marks them by hand. A banner on Today counts down the free months.
- A payment counts only when Novac's verify call confirms reference, amount, NGN and domain; webhooks only from Novac's address and only as a reason to ask. `scripts/trial.py` ends free months for demos.
- Planned, awaiting Novac KYC: automatic yearly renewal by card (not built).

## Demo class (2026-12-14, ADR 0031)
- "Try the demo class" gives anyone without a school email a private class (department `DEMO`) with made-up classmates, a Student/Class rep switch and "Add someone". Walled off from real classes, no photos, deleted after 7 days. "See how it works" is a tour with sample data that needs no account.

## Hosting (2026-12-16, ADR 0032)
- Owner chose Render's free tier (Docker web service + free Postgres, Frankfurt) for the competition; steps in docs/deploy-render.md. Sign-in email goes through Brevo's HTTPS API there (SMTP ports are blocked), the app file is a redirect to a public GitHub release, and the domain stays api.attendanz.com.ng. Not deployed or verified on Render yet.

## Class-open notice without Firebase (2026-12-16, ADR 0033)
- Swipeable, goes after check-in or when the class closes, for everyone in the course except whoever started it. Without Firebase the app asks the server once a minute while its process lives; a closed or frozen app hears nothing. Not tried on a real phone yet. On by default without Firebase (2026-12-30, owner's choice; Android's permission is asked once); with Firebase the student is still asked first, since Google would learn the phone.

## Statistics and the database (2026-12-30, ADR 0034 and 0035)
- The database moved from Render's free Postgres (expires after 30 days, no backups) to Neon's free plan (Frankfurt, Postgres 18). Render still runs the app server (sleeps after 15 minutes; an UptimeRobot ping on `/health` keeps it awake). `ATTENDANZ_DATABASE_URL` is set in Render's dashboard, never in the repo.
- The server counts things and times its own answers: numbers only, no person (daily counters, per-minute request timings kept 30 days). `uv run python -m attendanz.report` prints them.
- A hidden Stats screen (five taps on the version in About) shows them to the owner. Two locks on the server: the account's email is in `ATTENDANZ_ADMIN_EMAILS` and the admin password matches `ATTENDANZ_ADMIN_PASSWORD_HASH` (made with `backend/scripts/admin_password.py`; the password is never stored or committed). Five wrong tries lock the account for 30 minutes.

## Load and admission control (2026-12-30, ADR 0036)
- A burst test (`backend/tests/load/loadtest.py`, how-to in docs/load-test.md) showed 100 students in one second jamming the server: requests held database connections while waiting for worker threads, and failed after 30 s. A gate now lets 10 requests in at once (`ATTENDANZ_MAX_CONCURRENT_REQUESTS`, 0 = off); the rest wait. On Render's tenth of a CPU a whole class arriving together is slow (median 16 s) and sends many check-ins to review; spread over a minute it is fast. Local numbers only, not Neon or real phones.

## Privacy and security rules
- Record consent at registration. Read location only at check-in. No background tracking.
- Biometrics are sensitive under Nigeria's Data Protection Act (2023): ask before adding any new personal data collection.
- Never commit secrets (use backend/.env.example). Never log tokens, keys or selfies. TLS everywhere.

## Phases
1. Backend core: users, courses, sessions, token generation and verification, check-in endpoint, scoring stub. Done when unit tests cover token freshness, replay, and wrong-device cases.
2. Android app: login, lecturer session start with BLE broadcast, student scan, biometric-bound signing, offline queue. Code done 2026-12-05; hardware behaviour awaits docs/manual-tests/phase-2-two-phones.md on real phones.
3. Tiers, audio token, QR fallback, confidence scoring, offline start. Code done 2026-12-06; sound range, camera scanning and offline start on real phones await docs/manual-tests/phase-3-sound-qr-offline.md.
4. Selfie capture, face enrolment, review queue. Code done 2026-12-08; camera, picture quality and CSV saving on real phones await docs/manual-tests/phase-4-photos-review.md.
5. Reports, export, hardening, pilot.

- Owner reports (2026-12-19) that the Bluetooth check-in has been field-tested on real phones; the manual-test notes are not in the repo, so the Phase 2 to 4 "awaits" lines above are out of date for Bluetooth. Range and accuracy are still not measured or claimed.

## Working agreements
- For anything non-trivial, plan first and wait for my approval. Ask before choosing libraries or changing architecture.
- One phase at a time, small commits, tests for backend logic, run tests before saying something is done.
- Keep Bluetooth, audio and biometrics behind interfaces so logic can be tested without hardware. BLE cannot be tested on emulators, so write manual test steps for two real Android phones.
- Tell me plainly what you could not verify.
