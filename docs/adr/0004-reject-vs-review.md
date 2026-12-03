# 0004: What is rejected and what goes to review

Date: 2026-12-03. Status: accepted.

CLAUDE.md: never hard-reject on a machine score. We separate protocol errors from doubt.

**Rejected with an error, logged, not stored as attendance:** bad signature, reused nonce,
malformed payload, student not enrolled in the course.

**Stored with a low score and sent to review:** stale token, a device other than the bound
one, a device pending re-verification.
