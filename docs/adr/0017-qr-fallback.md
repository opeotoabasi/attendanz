# 0017: Live QR code as the last resort

Date: 2026-12-05. Status: accepted (Phase 3 plan; CameraX approved by the user on 2026-12-06).

**Context:** CLAUDE.md makes a live in-app QR code the last-resort fallback, for when
neither Bluetooth nor sound works (a phone that cannot broadcast, a noisy hall).

## Decision

- **Rep:** a **Show QR** button on the live session card shows the code full-screen at
  full brightness. A new code every 15-second window (token-spec section 5). It shows only
  while the rep keeps it open.
- **Student:** **Scan QR** under Check in opens the camera. When a code matching
  `ATZ1:...` is seen, the check-in goes ahead with a `qr` proof, after the fingerprint as
  usual. Camera frames stay in memory and are never saved or sent. Camera permission is
  asked at that moment (ADR 0019).
- **Weight:** a QR proof counts as a room signal for Lecture and Tutorial but scores 60,
  so QR-only check-ins go to review; it never counts for a Test (ADR 0015). The code text
  is not a link, so other scanner apps do nothing with it.

## Libraries

- **ZXing core** (Apache 2.0, plain Java, no Google Play services): draws the code on the
  rep's phone and reads it from camera frames on the student's phone. Works on phones
  without Google services, for example Huawei.
- **CameraX** (`androidx.camera`, Google's Jetpack camera library, same family as Compose)
  for the camera preview and frames. Rejected:
  `zxing-android-embedded`, whose latest release is 4.3.0 and whose maintenance we could
  not confirm; Google ML Kit, which needs Play services.
