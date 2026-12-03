# 0006: Hardware key attestation is verified from Phase 2

Date: 2026-12-03. Status: accepted.

**Decision:** Phase 1 stores the attestation data sent at device binding but does not
verify it. Phase 2 verifies the Android key attestation certificate chain server-side,
using real phones, to confirm the key is hardware-backed and requires biometric unlock.
