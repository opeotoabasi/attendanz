# Personal data inventory

Biometrics and other personal data are regulated under Nigeria's Data Protection Act (2023).
Every item the system collects is listed here with its reason and how long it is kept.
**Adding a new item requires the project owner's approval first** (see CLAUDE.md).

| Data | Collected from | Why | Kept for | Phase |
|---|---|---|---|---|
| School email | Sign-in, or an enrolment list (creates the account before the student's first sign-in; no consent is recorded until then) | Proves the student controls the school mailbox; account identity | Life of account | 1 |
| Matric number | Derived from the school email (not typed) | Ties the account to the student record | Life of account | 1 |
| Name | Suggested from the school email (the last word of the part before the matric number, e.g. "Edet"); the student can change it; or an enrolment list | Shown to the student, lecturers and class reps | Life of account | 1 |
| Department and entry year | Derived from the school email (not typed) | Puts the student in their class (ADR 0013) | Life of account | 2 |
| Class role (rep or assistant) | A rep code, or appointment by the rep | Who may run the class's courses and sessions | Until replaced or removed | 2 |
| Consent record (time, policy version) | Registration | Legal basis for processing | Life of account + legal retention | 1 |
| For students with no school email: the email address they give, the matric number they type, their name and photo | The student, at sign-up | Lets the class rep decide whether to admit them (ADR 0027) | Refused or undecided after 30 days: deleted. Approved: as for any account | 4 |
| Who marked a student present by hand, the reason (or "no reason", ADR 0041) and an optional note (may mention health) | Rep or assistant, when marking | Explains an attendance record with no check-in (ADR 0025). Also used for a class taken on paper before Attendanz, entered by a rep afterwards, with the reason "before_attendanz" (ADR 0037) | As long as the attendance record | 4 |
| Device public keys (the check-in key, and since ADR 0024 a second one for Open classes) and device ID | App, at device binding | Verifies that check-ins come from the student's bound phone | Until the device is unbound | 1 |
| Key attestation chain, and what it showed (security level, trust flags) | Phone's secure hardware, at device binding. The chain includes the phone's OS version, security patch level and bootloader state; it does **not** include IMEI, serial number or other device identifiers (the app does not request ID attestation) | Proves the signing key is in hardware and needs the student's fingerprint (ADR 0011) | Until the device is unbound | 2 |
| Check-in records (session, time, signals claimed and proven, score, status) | Each check-in | The attendance record itself | Per university records policy (to confirm) | 1 |
| IP address and user agent | Each check-in request | Abuse investigation (e.g. spotting relayed check-ins) | **90 days**, then deleted | 1 |
| GPS location | At check-in only, optional | Sanity check on the room; never the only proof. No background tracking. | With the check-in record (to confirm) | 3 |
| Enrolment photo of the face (encrypted) | The student, in the app (ADR 0020; a class rep's own is approved when sent, ADR 0040) | So a reviewer can compare selfies with it, by eye. Seen only by the student and the rep and assistants of their class and courses | Until the student deletes it, or at once if rejected (to confirm: when they leave the university) | 4 |
| Selfie (encrypted), with the gesture asked for | Check-in: every Test, a fifth of a Tutorial, a new phone, a phone without fingerprint unlock | A person checks who was holding the phone | **Deleted when reviewed**, or after 7 days | 4 |
| Firebase installation id of the student's phone | The app, only after the student asks to be notified (ADR 0022) | Sending "a class has opened" to that phone | Until they turn it off or sign out, or Google says the app is gone | 4 |
| Payments: reference, plan, amount, status, when made and confirmed, the period paid for; when the free months end | Novac, and the student choosing a plan (ADR 0030) | Whether the student may check in by themselves, and their receipts | Life of account (to confirm: tax and accounting rules may require longer) | 5 |
| Demo class: the name and email a visitor types (no school email), their phone key if they set one up, and what they do in the demo | The visitor, after agreeing on the demo form (ADR 0031) | Let judges and visitors try the app | **Deleted after 7 days** | 5 |
| Review decisions (who decided what, when) | The class rep or an assistant | Accountability for refusals | With the check-in record | 4 |
| Statistics, numbers only: daily counts (selfies deleted after review or after a week, check-ins rejected and why, details cleared, unapproved accounts and demo classes deleted) and, per minute and route, how many requests the server answered, how long they took and how many were slow or failed. No person, email, IP address, device or real web address is in them (ADR 0034) | The server, as things happen | To show that deletion happens, to see how the service is used and how fast it answers | Counts: kept (a number cannot identify anyone). Per-minute timings: 30 days, then deleted | 5 |
| Wrong admin passwords: the owner's account and the time (nothing else; the password is never stored) | The owner, on the hidden stats screen | Lock the screen after five wrong tries | Cleared on a correct password, otherwise a day | 5 |

## Shared with service providers

| Provider | What it receives | Why | Where | Notes |
|---|---|---|---|---|
| Brevo (email, ADR 0012) | School email address, 6-digit sign-in code; if the email's button is tapped, when it was tapped and the IP address of that tap (link tracking, which we cannot turn off) | Deliver the sign-in code | France (EU): a transfer outside Nigeria; state it in the privacy notice | Code expires in 10 minutes. Brevo keeps its own delivery logs under its terms |
| Render (the server, ADR 0032) | Every request the app makes while it passes through the server, and the files the server handles in memory (photos, selfies) before they are saved | Run the server | Frankfurt, Germany (EU): a transfer outside Nigeria; state it in the privacy notice. Before ADR 0032 the server ran on the owner's laptop in Nigeria | Render's free database is no longer used (it expired after 30 days and had no backups); the database moved to Neon on 2026-12-30 |
| Neon (the database, ADR 0034) | Everything the server stores: all the data in the tables above, including encrypted enrolment photos and selfies awaiting review | Run the database | Frankfurt, Germany (EU, AWS eu-central-1): a transfer outside Nigeria; state it in the privacy notice. Free plan: 1 GB, idle after 5 minutes | Backups and history on the free plan are short and not checked yet; a dump is the owner's own backup. The old Render database is deleted when it expires |
| Novac (payments, ADR 0030) | Name, email, the amount and our payment reference; the student types card or bank details on Novac's own page, never in our app | Take the payment | Nigeria | Only when the student chooses to pay. Novac keeps its own records under its terms |
| Google (Firebase Cloud Messaging, ADR 0022) | The installation id, IP address and app details of phones whose owner asked to be notified; for each notice: course code and title, session id, closing time | Deliver "a class has opened" | Outside Nigeria (to confirm where); state it in the privacy notice | Opt-in. No name, email or matric number. Turning it off deletes the id at Google |

## On the student's phone (Android app)

| Data | Why | Kept for |
|---|---|---|
| Email address a sign-in code was asked for | So the email's button can finish that sign-in (ADR 0029) | Until signed in, at most 15 minutes of use |
| Refresh token (encrypted with an Android Keystore key), access token (memory only) | Stay signed in | Until sign-out or expiry |
| Profile (email, matric number, role) | Show who is signed in | Until sign-out |
| Device id and the check-in key (the key never leaves secure hardware) | Sign check-ins | Until the phone is set up again |
| Queued check-ins (signed, waiting for the network) | Offline check-in | Until the server has judged them |
| Own check-in history (class, time, result) | Let the student see their record | **30 days** |
| Server clock offset | Correct a wrong phone clock | Ongoing |
| Selfie waiting to be sent, inside its queued check-in (encrypted with a Keystore key) | Offline check-in | Until the server has judged the check-in |
| Sessions prepared for planned lectures, with their secrets encrypted by a Keystore key (class reps and assistants only, ADR 0018) | Start a lecture with no internet | Until the lecture and its longest session are over and the server has been told of any start made with no internet; removed at sign-out |

**Attendance PDFs and CSV files.** Made when a rep asks, from the data above, and never stored
on the server. On the phone, a PDF or CSV made for saving, sharing or printing sits in the app's cache until
the next one is made or the person signs out; a file saved with "Save PDF" or "Save as CSV" is
wherever the rep chose, and from then on in their hands.

Backups and device-to-device transfer of app data are turned off.

**Permissions.** Bluetooth ("Nearby devices") to scan or broadcast, only while checking in
or running a session, and to show Android's "turn on Bluetooth?" box when the person taps it; on Android 12+ it is declared as never used for location. On Android
11 and older, Android requires the **location permission** (and Location switched on) for
any Bluetooth scan; the app never reads location. Notifications, to show that a session is
broadcasting and, for students who ask, that a class has opened. Biometric, to unlock the check-in key; the fingerprint never leaves the phone.

**Microphone and camera (Phase 3, ADR 0016, 0017, 0019).** The microphone listens for the
lecturer phone's sound code only while a student searches for their class (up to a minute),
and the camera is on only while the student scans the QR code. **Nothing is recorded, saved
or sent**: sound and camera pictures stay in the phone's memory just long enough to read the
code, and only the decoded token goes into the signed check-in (like the Bluetooth one). The
permissions are asked at that moment, never at install. A student who refuses can still
check in by Bluetooth. The consent text says this, and a student who agreed to an older
version is asked again before the microphone or camera is used (`consent_current`).

The rep's phone plays the sound code and shows the QR code: no microphone or camera.
Testing builds only: a **Sound test** card listens between Start and Stop (at most two
minutes) to measure range; nothing is saved or sent.

Never logged: tokens, session secrets, keys, signatures, nonces, one-time codes, selfies.
