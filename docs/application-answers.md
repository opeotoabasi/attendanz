# Competition application answers (draft, 2026-12-16)

Judging: technical implementation 40%, creativity 20%, campus impact 20%, presentation and demo 20%.
Payments run on Novac's test keys until live KYC; the text says so plainly.

## 1. What did your team build?
Attendanz is an Android app that takes lecture attendance with phones only: no card readers, beacons or paper. At each check-in it proves two things. Right place: the student's phone hears a code that changes every 15 seconds and only exists in the lecture room (Bluetooth, with sound and QR as fallbacks). Right person: the student unlocks with their fingerprint or face, and a hardware-backed key on their one bound phone signs the check-in. The whole class checks in at once while the class rep's timer runs, and names appear live on the rep's phone.

It also covers what real classrooms need: check-ins queue offline and sync later, a rep can mark a student present by hand with a recorded reason, doubtful check-ins go to a person for review instead of being rejected by a score, and the rep gets registers as CSV and printed PDF. A "Try the demo class" and a tour let anyone try it without a school email. The backend is FastAPI and PostgreSQL (about 460 automated tests, strict typing); the app is native Kotlin with Jetpack Compose.

## 2. Why this project? Why it matters on campus
Roll call in a big lecture wastes the first minutes of every class, one name at a time, and a friend can sign for you. Paper registers get lost and are counted by hand at semester end. Card readers and terminals cost money per hall and cards can be lent. Every student already carries a phone with a fingerprint sensor, a secure key store and Bluetooth, so we use what is already in the room. For a department that means no hardware budget, minutes returned to teaching, attendance a student cannot easily fake, and a register the rep can export in one tap. It is built around OAU's student email format and a class-rep workflow, and it keeps personal data to a minimum (microphone and camera only during check-in, selfies deleted after review).

## 3. How you used Novac
Attendanz is free for three months; after that a student pays N300 for 6 months or N500 for a year, and reps and assistants are always free. We built the payment on Novac's checkout API end to end:
- Initiate checkout (card, on Novac's page inside the app).
- Bank transfer: a Novac account number shown on our own themed screen.
- USSD: bank list and USSD code, also on our own screen.
- Verify transaction: the only thing that unlocks a plan. Our server accepts a payment only if Novac says successful for our reference, the exact amount, NGN and our domain.
- Webhook: accepted only from Novac's address and used only as a reason to ask Novac again, never as proof.
Keys live on the server only; the app never holds one. While testing in Novac's sandbox we found it can report an unpaid reference as successful, so the server also requires a recorded payment channel before granting anything. A student who has not paid cannot check in alone, but the rep can still mark them by hand, so nobody loses attendance. Everything was tested in Novac's test mode; going live needs our KYC to finish, and automatic yearly renewal by card is planned for after that.

## 4. GitHub repository (optional)
https://github.com/opeotoabasi/attendanz (currently private; make it public, or add the judges as collaborators, only after checking no secrets are in it).
