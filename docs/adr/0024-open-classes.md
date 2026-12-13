# 0024: Open classes, the default, with no fingerprint

Date: 2026-12-13. Status: accepted by the project owner.

**Context:** a lecture check-in should be possible just by being near the rep's phone. The
check-in key from ADR 0010 cannot sign without a fingerprint, so a second key is needed.

## Decision

- A fourth tier, **Open**: one proven signal (Bluetooth or sound), one tap, no fingerprint,
  no selfie. It is preselected when a session is started, and prepared (offline) sessions are
  Open. Lecture, Tutorial and Test are unchanged.
- Each bound phone may hold a second hardware key that needs no unlock. The server accepts
  it **only** for Open sessions. New bindings send it with the main key; an older binding adds
  it once, signed with the main key (`POST /devices/open-key`).
- In an Open session `device_key_not_biometric` and `device_attestation_missing` are not
  flagged. Everything else still sends a check-in to review, including a new phone awaiting
  re-verification (which still takes its one selfie), a QR code on its own, and the rep's and
  assistants' own check-ins.
- A change of fingerprints still wipes both keys: the app prepares the main key before it
  uses the second one.
- With no internet the phone does not know the tier, so it asks for the fingerprint, which
  every tier accepts.

## Trade-off

Open proves the right phone was nearby, not the right person. A lent or borrowed unlocked
phone counts. The second key is not covered by key attestation. Use Lecture or above when the
person matters.

Replaces "Lecture: BLE token + device biometric" as the default.
