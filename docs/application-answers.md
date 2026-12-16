# Competition application answers (draft, 2026-12-16)

Limit: 1000 characters per question (checked with wc -m). Judging: technical 40%, creativity 20%, campus impact 20%, presentation and demo 20%. Payments run on Novac test keys until live KYC; the text says so.

## 1. What did your team build?
Attendanz is an Android app that takes lecture attendance with phones only: no card readers, beacons or paper. Each check-in proves the right place (the phone hears a code that changes every 15 seconds, over Bluetooth, with sound and QR fallbacks) and the right person (fingerprint or face unlock, signed by a hardware key on the student's one bound phone). The whole class checks in at once and names appear live on the rep's phone. Doubtful check-ins go to a person for review, never rejected by a score. It works offline, reps can mark a student present by hand with a reason, and registers export as CSV or PDF. Native Kotlin app, FastAPI and PostgreSQL backend, about 460 automated tests. Payments use Novac. The two-phone room test is still to do.

## 2. Why this project? Why it matters on campus
We are students, and roll call eats the first minutes of every big lecture. A friend can sign for you, paper sheets get lost, and reps count them by hand at semester end. Card readers cost money for every hall and cards can be lent. Every student already carries a phone with a fingerprint sensor and Bluetooth, so Attendanz needs no hardware budget. The class checks in at once, so lecture time comes back. Registers are harder to fake. A student with a dead phone is marked by the rep with a reason, so nobody is lost. Reps get registers in one tap. It follows how OAU works: matric number from the school email, class by department and entry year, and the class rep runs the register. It collects little data and deletes selfies after review.

## 3. How you used Novac
After three free months a student pays N300 for 6 months or N500 a year through Novac. We pay the fee, and reps are free. We used Novac checkout for card (inside the app), bank transfer and USSD on our own screens. Only Novac's verify call unlocks a plan: reference, amount, NGN and domain must match. Webhooks are accepted only from Novac's address, and only as a reason to ask again. Keys stay on the server, not in the app. In testing we found the sandbox can report an unpaid payment as successful, so we also require a recorded payment channel. Unpaid students can still be marked by their rep. It works end to end in test mode; live mode waits on KYC.

## 4. GitHub repository (optional)
https://github.com/opeotoabasi/attendanz (currently private; make it public, or add the judges as collaborators, only after checking no secrets are in it).
