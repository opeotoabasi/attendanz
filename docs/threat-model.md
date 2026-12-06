# Threat model (starting point)

What the system must prove at each check-in: **right place** (the phone was in the room)
and **right person** (the enrolled student was holding it). This file lists the known
ways that can fail and what limits each one. It grows with each phase.

| # | Threat | What limits it | What remains |
|---|---|---|---|
| 1 | **Token relayed live.** A student in the room forwards the BLE token over the internet to a friend elsewhere, who checks in with their own phone. | 15 s window; audio token and GPS sanity check on higher tiers; scoring and review. | Device binding and biometrics prove *who holds the phone*, not *where it is*. Lecture tier (BLE only) is exposed. No phone-only design fully closes this. |
| 2 | **Offline queue abused.** A queued check-in is replayed or forged later. | Token must match a window inside the session; signed by the bound key; nonce single-use; 24 h upload limit; phone timestamp must agree with the window; marked offline and scored lower. | The phone controls its own clock, so offline check-ins are weaker evidence. |
| 3 | **Class rep starts phantom sessions** so friends can check in. | Lecturer sees every session for their course; sessions are "unconfirmed" until the lecturer confirms the class rep; the class rep's own check-in always goes to review; a class rep never reviews their own check-in. | A confirmed class rep can still collude; lecturer audits are the backstop. |
| 4 | **Session secret leaks** from a rooted or stolen lecturer/class-rep phone. | One secret per session; encrypted at rest on the server; never sent to students; ends with the session. | The current session's tokens are exposed for its duration. |
| 5 | **A phone's clock drifts.** On the broadcasting phone every token would be wrong; on a student's phone the window would be guessed wrong. | Broadcasting app uses the server-time offset from the start-session response. The advert carries the window's low 16 bits, so the student's phone needs its clock only to within ~5.6 days (ADR 0009). | Test on real phones with a deliberately wrong clock. |
| 6 | **Signed bytes differ between Kotlin and Python**, so every signature fails. | One written spec (`token-spec.md`) and shared test vectors (`checkin-v3.json`) that the backend and the Android `:core` tests both check. | Only fully proven on real phones. |
| 7 | **Device key not really in hardware**, not biometric-bound, or on a rooted phone. | Android key attestation verified server-side against Google's root keys, with a per-student challenge (ADR 0011). Any problem flags every check-in from that phone for review. | Attestation does not show whether the key is invalidated when fingerprints change (tested on real phones). No revocation-list check until Phase 5. A leaked attestation key from a compromised phone model could fake all of this. |
| 8 | **Someone else signs in with a student's email** (shared or stolen mailbox). | One-time codes; one active device per student; re-binding goes to review. | Email proves mailbox control, not identity. The Phase 4 face check is the real identity proof. |
| 9 | **Replay of a captured check-in.** | Nonce is single-use (enforced by a unique database constraint); signature covers the nonce. | None known. |
| 10 | **Sensitive values in logs.** | Logger redaction filter (backend); secrets typed as `SecretStr`; tests check both, and an integration test checks a real check-in logs no token, nonce, signature or secret. | Code must still avoid logging these values deliberately. |
| 11 | **Fake courses.** Any student can create a course and become its (unconfirmed) class rep. | Sessions stay "unconfirmed" until a lecturer accepts the invite and confirms the rep; lecturer views show this. | A fake course can still collect check-ins from students enrolled in it; nothing official relies on unconfirmed sessions. |
| 12 | **Brute-forcing sign-in codes.** | 6-digit code, 10 min life, 5 wrong tries locks it, 5 codes per 15 min per email. | No per-IP limit yet (Phase 5). |
| 13 | **Stolen refresh token.** | Swapped at every use. An old token coming back signs the person out everywhere (except within 60 s of a swap whose new token was never used: a lost reply, ADR 0002 update). | Within that minute a thief can get tokens, but is caught the next time either side presents a retired token. |
| 14 | **Sound token replayed or relayed.** A recording of the sound code played elsewhere, or relayed live. | Same 15 s window as Bluetooth; a recording is stale within 45 s; Test tier needs Bluetooth *and* sound proven, so relaying one signal is not enough (ADR 0015). | Relaying both live is as hard as relaying Bluetooth alone; sound rarely passes through walls, which is its point. |
| 15 | **A photo of the QR code forwarded** to someone outside the room. | New code every 15 s; QR counts for Lecture and Tutorial only, scores 60 and goes to review, and never counts for a Test (ADR 0017). | A quick relay still reaches a human reviewer, who decides. |
| 16 | **Prepared session secrets sit on reps' phones** up to 24 h ahead (ADR 0018). | Stored encrypted with a Keystore key, removed at sign-out; replaced when the timetable changes, a lecture is cancelled or an assistant is removed (the old session is retired, so tokens from a removed person's copy fall outside it and go to review); a check-in still needs a student's bound phone and fingerprint. | A rep who is compromised (rooted phone, unlocked phone in a thief's hands) exposes that lecture's tokens, no worse than sharing a live session's tokens. |
| 17 | **A phone starts a lecture offline that the server cancelled or replaced.** | Check-ins are kept, never lost: they get `lecture_cancelled` or fall outside the retired session, and go to review. | Reviewers must read these flags (Phase 4). |

## Not verifiable before Phase 2

Anything involving Bluetooth, the Android Keystore or BiometricPrompt. Phase 1 tests use
software keys that imitate the phone's signing. Hardware behaviour is first tested on two
real Android phones in Phase 2.
