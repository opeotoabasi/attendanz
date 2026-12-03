# Personal data inventory

Biometrics and other personal data are regulated under Nigeria's Data Protection Act (2023).
Every item the system collects is listed here with its reason and how long it is kept.
**Adding a new item requires the project owner's approval first** (see CLAUDE.md).

| Data | Collected from | Why | Kept for | Phase |
|---|---|---|---|---|
| School email | Sign-in, or an enrolment list (creates the account before the student's first sign-in; no consent is recorded until then) | Proves the student controls the school mailbox; account identity | Life of account | 1 |
| Matric number | Derived from the school email (not typed) | Ties the account to the student record | Life of account | 1 |
| Name | Enrolment list entered by the lecturer or class rep (optional) | Shown to lecturers and class reps | Life of account | 1 |
| Consent record (time, policy version) | Registration | Legal basis for processing | Life of account + legal retention | 1 |
| Device public key and device ID | App, at device binding | Verifies that check-ins come from the student's bound phone | Until the device is unbound | 1 |
| Key attestation chain, and what it showed (security level, trust flags) | Phone's secure hardware, at device binding. The chain includes the phone's OS version, security patch level and bootloader state; it does **not** include IMEI, serial number or other device identifiers (the app does not request ID attestation) | Proves the signing key is in hardware and needs the student's fingerprint (ADR 0011) | Until the device is unbound | 2 |
| Check-in records (session, time, signals, score, status) | Each check-in | The attendance record itself | Per university records policy (to confirm) | 1 |
| IP address and user agent | Each check-in request | Abuse investigation (e.g. spotting relayed check-ins) | **90 days**, then deleted | 1 |
| GPS location | At check-in only, optional | Sanity check on the room; never the only proof. No background tracking. | With the check-in record (to confirm) | 3 |
| Face template or match result | Enrolment, against student ID | Identity check | Life of account | 4 |
| Raw selfie | Check-in (higher tiers) | Human review | Short-lived encrypted storage, **deleted after review** | 4 |

Never logged: tokens, session secrets, keys, signatures, nonces, one-time codes, selfies.
