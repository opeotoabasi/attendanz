# 0005: Re-binding a device before Phase 4

Date: 2026-12-03. Status: accepted.

**Decision:** when a student binds a new phone, or their key is wiped because the phone's
fingerprints changed, the new device is `pending_reverification`. Its check-ins are
accepted but sent to review. From Phase 4, re-verification is a selfie checked against the
enrolled photo.
