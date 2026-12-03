# 0011: How key attestation is verified

Date: 2026-12-03. Status: accepted. Implements ADR 0006 for Phase 2.

**Decision:**

1. `POST /devices/challenge` issues a 10-minute challenge bound to the student
   (stateless: version, user id, expiry, random bytes, HMAC with a key derived from the
   server's JWT secret).
2. The app creates its Keystore key with that challenge and sends the public key plus the
   attestation certificate chain to `POST /devices`.
3. The server checks, with `cryptography` and a small DER reader (no new dependency):
   - every certificate is signed by the next, intermediates are in date, the chain ends at
     a **Google attestation root key** (`attestation_roots.pem`; trusted by key, since Google
     re-issued its RSA root with the same key), and only the leaf has a key description;
   - the leaf's key is the key being bound, and its challenge is the one issued;
   - the key is in TEE or StrongBox, is EC P-256, and can sign;
   - the hardware requires a strong biometric, and only that, for every signature
     (`userAuthType` = biometric only, no `noAuthRequired`, no auth timeout);
   - the bootloader is locked and boot is verified.
4. Each problem becomes a **device trust flag**, stored on the device and copied onto
   every check-in from it, which sends the check-in to review:
   `device_attestation_missing`, `device_attestation_invalid`,
   `device_key_not_biometric` (ADR 0010), `device_integrity_doubtful`.
   Binding never fails because of attestation.

**Not yet (Phase 5):** Google's attestation revocation list; checking the attesting app's
package name and signing certificate (with Play Integrity). The server cannot see whether
the key really is invalidated when fingerprints change; that is checked on real phones
(docs/manual-tests/).

**Consequences:** rooted or unlocked phones, emulators and phones with broken attestation
can still be used, but every check-in from them is reviewed. Some real phones produce
certificates that are not strict DER (one of Google's own samples does); those read as
`device_attestation_invalid`. If that turns out to be common on students' phones, revisit.
