# 0019: Microphone and camera, and asking for consent again

Date: 2026-12-05. Status: accepted (approved by the user for Phase 3).

**Context:** the sound token (ADR 0016) needs the microphone and the QR code (ADR 0017)
needs the camera. CLAUDE.md says to ask before any new personal data collection
(Nigeria's Data Protection Act 2023).

## Decision

- **What is used:** the student's microphone, only after the student taps Listen for sound
  (at most a minute), and the camera, only while Scan QR code is open. On the rep's phone,
  the speaker plays the sound; no microphone or camera.
- **What is kept:** nothing. Sound and camera frames stay in the phone's memory and are
  thrown away as soon as the token is read. Only the token goes into the signed check-in,
  as today. No recording, photo, voice or background noise is stored or sent. (Phase 4's
  liveness selfie is a separate decision.)
- **Permissions:** Android's microphone and camera permissions are asked at the moment of
  first use, not at install. A student who refuses can still check in by Bluetooth.
- **Consent again:** the consent text gains a sentence on the microphone and camera, and
  the policy version changes. `GET /auth/me` says whether the student's recorded consent is
  for the current version. If not, the app shows the new text before using the
  microphone or camera, and `POST /auth/consent` records the new version and time.
  Bluetooth check-ins keep working meanwhile: no new data reaches the server.
- `docs/data-inventory.md` lists the microphone and camera use with "not stored".

## Added 2026-12-08: sound test in testing builds

Debug builds show a **Sound test** card (after consent) that listens to another phone's
sound token to tune its range: only between Start and Stop, at most two minutes, nothing
saved or sent. Release builds do not have it.
