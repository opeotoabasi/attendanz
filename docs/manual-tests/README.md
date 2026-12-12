# Manual tests

Automated tests cannot reach the Bluetooth radio, the phone's secure hardware or the
fingerprint prompt, and emulators cannot do Bluetooth Low Energy. These guides fill that gap
with steps on real phones.

| Guide | Phase | Phones |
|---|---|---|
| [phase-2-two-phones.md](phase-2-two-phones.md) | 2: sign-in, class and timetable setup, phone setup, broadcast, check-in, offline queue | 2 Android |
| [phase-3-sound-qr-offline.md](phase-3-sound-qr-offline.md) | 3: sound token, QR code, Test tier, consent asked again, starting with no internet | 2 Android (3 helps) |
| [phase-4-photos-review.md](phase-4-photos-review.md) | 4: photo approval, selfies, review, the register and CSV | 2 Android |
| [timer-notices-opening.md](timer-notices-opening.md) | Opening animation, session timer, "class has opened" notices | 2 Android |

When you run a guide, copy its results table into a new file
`results/YYYY-MM-DD-<phones>.md` (for example `results/2026-12-10-tecno-spark-samsung-a14.md`)
and fill it in. Note anything surprising, even if the test "passed".
