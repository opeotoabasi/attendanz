# Attendanz

**Attendance for university lectures, from the phones already in the room. No card readers, no beacons, no paper.**

![Student finds the class, the rep's live radar, and a bank-transfer payment](docs/images/screens.png)

Every check-in proves two things:

1. **Right place.** The student's phone heard a code that changes every 15 seconds and only exists inside the lecture room.
2. **Right person.** The enrolled student unlocked *that* phone with their fingerprint or face, and a key locked inside the phone's hardware signed the check-in.

It is built around how Obafemi Awolowo University works: the matric number comes from the school email, a class is a department plus an entry year, and the class rep runs the register.

> **Status (December 2026).** Built for the Novac student competition. Android only. The Bluetooth check-in has been tried on real phones. The server runs on Render's free tier and payments run in **Novac's test mode** until the live keys are approved. See [What is not finished](#what-is-not-finished).

## Try it

- **Download (Android 8 or newer):** https://api.attendanz.com.ng/download — or the file directly from the [releases page](https://github.com/opeotoabasi/attendanz-app/releases/latest).
- No school email? Tap **Try the demo class** on the sign-in screen for a private class with made-up classmates, a Student / Class rep switch and "Add someone". It is walled off from real classes and deleted after 7 days.
- **See how it works** is a short tour with sample data. It needs no account.

Your phone will warn that the app is not from the Play Store. That is expected for a pilot build.

## How a class runs

```mermaid
sequenceDiagram
    participant Rep as Class rep's phone
    participant S as Server
    participant Stu as Student's phone
    Rep->>S: Start attendance (course, minutes)
    S-->>Rep: session secret (over TLS, never sent to students)
    Rep-->>Stu: Bluetooth advert: token = HMAC(secret, session, 15 s window)<br/>sound and QR as fallbacks
    Stu->>Stu: hears the token, unlocks with fingerprint or face
    Stu->>S: check-in signed by the hardware key (nonce, token, device id)
    S->>S: token fresh? right device? signature valid? nonce unused?
    S-->>Stu: accepted, or sent for review
    S-->>Rep: names appear live on the radar
```

The rep taps **Start attendance** and picks the minutes (1 to 60). Students' phones find the class and ask for the fingerprint. Names pop up on the rep's radar as they arrive, and the whole class checks in at once rather than one name at a time. Doubtful check-ins go to a person for review; nothing is refused on a machine score.

## Why it is hard to fake

| Defence | What it stops |
|---|---|
| Token = truncated HMAC-SHA256 of the session secret and the 15-second window; the server accepts ±1 window | A screenshot or a relayed code, a few seconds later |
| The session secret goes only from the server to the rep's phone, never to students | A student minting their own tokens |
| One active phone per student; a new phone is "pending re-verification" and its check-ins are reviewed | Signing in on a friend's phone |
| Hardware-backed key (Android Keystore) unlocked by biometrics; **invalidated when the phone's biometrics change** | Adding someone else's fingerprint |
| Each check-in is signed (ECDSA P-256) and carries a nonce; reused nonces and bad signatures are rejected outright | Replay and forgery |
| Key attestation checked against Google's roots; problems become flags that send check-ins to review | Rooted or emulated phones |
| Test-grade sessions need Bluetooth **and** sound together, plus a selfie with a random gesture, reviewed by a person | A single spoofed signal |
| The enrolment photo is approved by the rep; selfies are compared by people, never by software | Machine bias deciding who is "present" |

Exact byte layouts and test vectors: [`docs/token-spec.md`](docs/token-spec.md) and [`docs/test-vectors/`](docs/test-vectors/), shared by the backend and the app. Threats and mitigations: [`docs/threat-model.md`](docs/threat-model.md).

### Strictness tiers

| Tier | What a check-in needs |
|---|---|
| **Open** (default) | A Bluetooth or sound token, signed by the bound phone. No biometric. |
| **Lecture** | A token plus the device fingerprint or face unlock. |
| **Test** | Bluetooth and sound together, plus a selfie with a gesture, reviewed by a person. |

## Built for real classrooms

- **Offline check-ins.** With no internet the check-in is saved on the phone and sent later (accepted up to 24 hours after the class). A student waits at most 8 seconds for the server.
- **Marking by hand.** The rep or an assistant marks a student present with a recorded reason. The student sees it and it can be undone. Nobody can mark themselves.
- **Fallbacks.** If Bluetooth leaks into the next room the app uses a near-ultrasonic sound token (our own modem, in plain Kotlin with Reed–Solomon error correction); a live QR is the last resort.
- **No fingerprint sensor?** A selfie with a gesture takes its place. Never a PIN or pattern.
- **Registers.** Per-course and per-semester statistics, CSV export, and printed PDF registers made on request and never stored.
- **A planned timetable.** Weekly slots become lectures; a rep can start one 15 minutes early, or start an unscheduled session at any time. Planned lectures can be started with no internet.
- **A notice when class opens.** Swipeable, with a countdown and a Check in button, gone after you check in. See [ADR 0033](docs/adr/0033-class-open-notice-without-firebase.md) for its limits.

## Paying with Novac

Attendanz is free for three months. After that a student pays **₦300 for 6 months or ₦500 for a year** through Novac. Attendanz pays Novac's fee, so the student pays exactly the price shown. Class reps, assistants and staff are always free. A student who has not paid cannot check in alone, but their rep can still mark them by hand, so nobody loses attendance because of a payment.

**Novac features used:**

| Feature | Where |
|---|---|
| Initiate checkout (card) | Novac's own page, shown inside the app. There is no script bridge and the page is never read, so card details go only to Novac. |
| Bank transfer | A Novac account number shown on our own themed screen, with a copy button. |
| USSD | The bank list and USSD code, on our own screen. |
| Verify transaction | The **only** thing that unlocks a plan. The server accepts a payment only if Novac says it was successful for our reference, the exact amount, NGN, and the domain of our keys (test keys can never grant from live, and the reverse). |
| Webhook | Accepted only from Novac's address, and used only as a reason to ask Novac again. The body is never believed. |

The keys live only on the server. The app never holds one, and Novac's Android SDK is not used because it would put a key in the app.

**A finding from testing:** Novac's sandbox can report an unpaid reference as `successful` the moment it is started or verified. Without a defence, every student could have had a plan for nothing. The server therefore also requires that Novac recorded *how* the payment was made (the channel) before granting anything, and only asks Novac after the student has finished or pressed "I have paid". The full decision and test results are in [ADR 0030](docs/adr/0030-payments.md).

Planned, awaiting Novac's approval: live mode and automatic yearly renewal by card.

## Privacy

- The microphone and camera run only during check-in, and nothing is kept. Location is never tracked.
- Selfies live in short-lived encrypted storage and are deleted after review, or after 7 days.
- IP address and user agent on check-ins are deleted after 90 days.
- Every piece of personal data, why it is kept and for how long is listed in [`docs/data-inventory.md`](docs/data-inventory.md), written with Nigeria's Data Protection Act (2023) in mind.

## Where it runs

The server runs on Render (Frankfurt) at `https://api.attendanz.com.ng`, with a free PostgreSQL database; sign-in emails go through Brevo and payments through Novac. The app file is served from a public GitHub release. Steps to deploy it yourself: [`docs/deploy-render.md`](docs/deploy-render.md).

## Architecture

| Part | What |
|---|---|
| [`android/`](android/) | Native Kotlin app: Jetpack Compose and Material 3, Bluetooth LE, BiometricPrompt and Android Keystore, Room, WorkManager, DataStore. No dependency-injection framework (`AppContainer` wires things by hand). `:core` is plain Kotlin and holds the token, advert, signature and sync logic behind interfaces so it is testable without hardware. |
| [`backend/`](backend/) | Python 3.12, FastAPI, SQLAlchemy 2.0, Alembic, PostgreSQL 16, Pydantic v2. Strict typing (mypy), lint and format (ruff), managed with uv. |
| [`docs/`](docs/) | Specs, 33 decision records in [`docs/adr/`](docs/adr/), the threat model, the data inventory and manual test scripts for real phones. |
| `render.yaml`, `backend/Dockerfile` | Deployment to Render's free tier ([`docs/deploy-render.md`](docs/deploy-render.md), [ADR 0032](docs/adr/0032-hosting-on-render.md)). |

Sign-in is a one-time code sent to the student's school email; the matric number is derived from the email, never typed. Sign-in emails go through Brevo.

## Run it yourself

**Backend**

```bash
cd backend
uv sync
cp .env.example .env            # fill in the CHANGE_ME values
uv run alembic upgrade head
uv run uvicorn attendanz.main:app --reload     # http://localhost:8000/docs
uv run pytest tests/unit                       # no database needed
```

Setting up the local database, the full test suite and the email provider is covered in [`backend/README.md`](backend/README.md). In development, sign-in codes are printed to the server's terminal.

**Android**

```bash
cd android
./gradlew :core:test :app:testDebugUnitTest :app:assemblePilot
```

`assemblePilot` makes the debug app without the debugger attached, so it runs smoothly on a phone. Details, the optional end-to-end test and how to point the app at a local server are in [`android/README.md`](android/README.md). Bluetooth cannot be tested on an emulator, so [`docs/manual-tests/`](docs/manual-tests/) has step-by-step scripts for two real phones.

## Tests

- **Backend:** 463 automated tests (token freshness, replay, wrong device, tiers and scoring, offline sync, payments against a fake Novac, the demo class, registers and PDFs) plus ruff and strict mypy. A pre-push hook and GitHub Actions run the same checks.
- **Android:** JVM tests for the core logic against the shared test vectors, plus Robolectric screenshot tests for the screens.
- **Real phones:** the Bluetooth check-in has been tried by the team on real Android phones. Bluetooth cannot run on an emulator, so [`docs/manual-tests/`](docs/manual-tests/) has the step-by-step scripts for two phones.

## What is not finished

Stated plainly, so nothing here is oversold:

- Bluetooth range and accuracy in a full lecture hall are not measured or claimed. The sound and QR fallbacks exist for halls where Bluetooth bleeds into the next room.
- Payments run in Novac's **test mode**. Going live waits on Novac's approval, and the live flow needs one more check with live keys.
- Class-open notices work only while the app's process is alive. Waking a closed app needs Firebase, which is not set up.
- The app is Android only; iOS is planned later.
- The server runs on a free tier that sleeps when idle, with a database that expires after 30 days and has no backups. That is fine for a competition and not for a real rollout; see the cost notes in [ADR 0032](docs/adr/0032-hosting-on-render.md).

## Decisions and rules

Every significant decision is written down with its reasons in [`docs/adr/`](docs/adr/). Project rules, phases and working agreements are in [`CLAUDE.md`](CLAUDE.md).
