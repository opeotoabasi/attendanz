# 0010: Phones without a strong biometric, until the Phase 4 selfie

Date: 2026-12-03. Status: accepted.

**Context:** Android only lets "Class 3" (strong) biometrics protect a Keystore key. Most
fingerprint sensors are Class 3; most face unlock is not. CLAUDE.md says phones without a
fingerprint sensor use the liveness selfie as the second factor, never a PIN or pattern,
but the selfie arrives in Phase 4.

**Decision:**

- If the phone has a strong biometric but none enrolled, the app asks the student to enrol
  a fingerprint. It does not fall back.
- If the phone has no strong biometric, the app creates a hardware key **without** user
  authentication. It still shows the system biometric prompt (face unlock, weak) where
  available, as a presence check; it never offers a PIN, pattern or password.
- The server learns which kind of key it is from key attestation (ADR 0011), not from the
  app's word, and flags every check-in from such a key `device_key_not_biometric`, so it
  goes to review.
- From Phase 4, these phones take a liveness selfie at check-in instead.

**Consequences:** students with such phones can attend from day one, but their check-ins
create review work until Phase 4. The pilot report should count them.
