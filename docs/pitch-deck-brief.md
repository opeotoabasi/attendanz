# Brief for a pitch deck: Attendanz

You are making a pitch deck for a student competition. Read all of this first. Everything below
is true of the product today unless it says "planned" or "not yet". Do not invent numbers.
Where a figure is missing, leave a visible placeholder like [X].

## 1. The one-line pitch
Attendanz takes university attendance on the phones students already own, and proves two things
at every check-in: **the phone was in the room, and the right student was holding it.**
No card readers, no beacons, no paper, no shouting. Tagline: **"Right place. Right person."**

## 2. The audience and what they score
Competition judges, a Novac-sponsored event for OAU (Obafemi Awolowo University) students.
Scoring: **Technical implementation 40%** (code quality, reliability, real Novac payment
integration) · **Creativity and innovation 20%** · **Campus impact 20%** (how directly it solves a
real OAU student problem) · **Presentation and demo 20%** (clear walkthrough, working live demo).
Spend the most slides on the 40%, and make the demo and the Novac integration unmistakable.

## 3. The problem (campus impact)
- Attendance is taken by shouting names, or by passing a paper list. It eats lecture time
  ([X] minutes per class: the team will time a real one), is noisy and chaotic.
- Friends answer for friends. A rep who misses your voice marks you absent.
- Reps retype names into spreadsheets at night. Totals are slow and disputed.
- Students cannot see where they stand until it is too late. Many courses require a minimum
  attendance for exams (confirm the exact OAU rule before stating a percentage).

## 4. Why the usual fixes fall short
**Hardware (card readers, fingerprint terminals, Bluetooth beacons, RFID gates)**
- Cost money to buy, install in every hall, power, secure and repair. One room at a time.
- Queues at the door; a card can be swiped by a friend; shared terminals are unhygienic.
- They are not where the students are: lecture halls are many, borrowed and changing.
**Manual and low-tech modes (roll call, paper, shared links or QR codes, forms)**
- Slow, forgeable, retyped by hand. A shared QR code or form link can be sent to a friend
  outside the room. GPS alone can be faked.
**Attendanz:** zero hardware to buy, works in any room, and every check-in is signed by the
student's own phone. The "hardware" is the phone everyone already carries.

## 5. How it works (4 steps, for a diagram)
1. The class rep taps **Start attendance**, picks the course and a timer (1 to 60 minutes).
2. Their phone broadcasts a code that **changes every 15 seconds**, over Bluetooth and as a
   near-silent sound. A QR code is the last-resort fallback.
3. The student's phone hears it, they confirm with **fingerprint**, and a key held in the phone's
   secure hardware **signs** the check-in.
4. The server checks the code is fresh, the phone is the student's one bound phone, and the
   signature is valid. Doubtful ones go to a person, never to an automatic refusal.
The rep watches names arrive live on a radar screen and ends with a one-sheet register.

## 6. Security (a major strength: give it its own slide, or two)
- **A code that cannot be reused or forwarded:** HMAC-SHA256 rotating tokens, valid ±1 window
  (15 s). The secret goes only from server to the rep's phone over TLS, never to students.
- **Proof of the right phone:** a hardware-backed key (Android Keystore) signs each check-in. The
  server verifies the phone's key attestation against Google's roots. One active phone per student.
- **Proof of the right person:** fingerprint unlock. If the phone's biometrics change, the key is
  invalidated and must be re-verified. Phones without a fingerprint use a selfie as the second
  factor (never a PIN or pattern).
- **Replay and tamper protection:** every check-in carries a one-time nonce and is signed; reused
  nonces and bad signatures are rejected and logged.
- **Two room signals for high-stakes classes:** Bluetooth AND sound must both be proven for a test.
- **A human in the loop:** low-confidence check-ins go to a review queue (rep marks match, no
  match or unsure). Machines never hard-reject on a score. No automatic face recognition.
- **Privacy by design (Nigeria Data Protection Act 2023):** consent recorded at sign-up;
  microphone and camera used only during a check-in and nothing recorded; location never tracked;
  selfies and photos encrypted, selfies deleted after review or 7 days; IP address and device
  details deleted after 90 days; a published data inventory.
- **Safe sign-in:** emailed one-time codes, rotating refresh tokens with theft detection.

## 7. Manual modes, done accountably (a strength, not a weakness)
Real classes have dead phones. Attendanz makes the manual path **first-class and auditable**:
- The rep can **mark someone present by hand with a reason** (No phone, Phone dead, App problem,
  Other with a note). It records who marked, shows the student, and can be undone. A rep can
  never mark themselves.
- **Offline check-ins:** signed on the phone, saved, sent when data returns (within 24 hours),
  marked and scored lower.
- **Offline start:** a rep can start a planned lecture with no internet.
- **Fallbacks, in order:** Bluetooth, sound, QR. Sound exists because Bluetooth can leak
  into the next room.
- **Strictness the rep chooses:** Open (nearby is enough), Lecture (+ fingerprint), Test (Bluetooth
  AND sound, plus a reviewed selfie).

## 8. Complete feature list (show all of it, grouped)
**Students:** sign in with the school email (matric number derived from it, never typed) · one
bound phone · check in by Bluetooth and sound together, or QR · fingerprint confirmation ·
offline queue · check-in history and receipts · per-course attendance percentages (orange when
below 75%) · weekly timetable · enrolment photo · light, dark or follow-phone appearance ·
privacy and data page · in-app tour · notification when a class opens (planned: needs push set-up).
**Class reps and assistants:** claim a class with a one-time rep code, or declare themselves rep
when a class has none · invite link for the class · appoint assistants · set courses, semester
dates and Monday to Friday timetable · start attendance from a lecture or unscheduled · timer
dial and +5 minutes · live radar with arriving names · who is missing · show QR · review queue ·
mark by hand with a reason · approve students who have no school email.
**Registers and reports:** per-class register · one-sheet **tick-sheet PDF by matric number**
(portrait or landscape, extra page when long) · totals PDF · CSV · save, share and print.
**For visitors:** a **demo class** with made-up classmates for anyone with no school email, a
Student/Class-rep switch, add-a-second-person · a download page with QR code.
**Platform:** Android app (Kotlin, Jetpack Compose), FastAPI + PostgreSQL backend, Novac payments,
branded emails, a custom domain (attendanz.com.ng), 450+ automated tests.

## 9. Novac: give it one or two pages of its own (strongly recommended: it is in the 40%)
**Page 1: The experience.** Three months free per student. Then **₦300 for 6 months or ₦500 for a
year**, paid through Novac: **bank transfer, USSD, card, OPay or PalmPay**, without leaving the
app. Reps and assistants pay nothing. The app shows the countdown banner, the plan choice, then
the payment screens (our own themed screens for transfer and USSD, Novac's page for card), then
**"Confirming your payment…"** and a **"Payment received"** message with the date paid to. Show
screenshots. Say plainly that it runs in **Novac's test mode: no real money moves**.
**Page 2: How a payment is trusted (the engineering).** A diagram: App → Attendanz server → Novac.
- Novac's keys live **only on our server**; the app never decides a payment succeeded.
- The server **asks Novac to verify** and checks reference, amount, currency and test/live domain;
  each payment counts **once**, however often it is told.
- Novac's webhook is accepted **only from Novac's address**, and only as a reason to ask.
- Missed webhooks are recovered by a catch-up check; reversals take the time back.
- Found and handled: in test mode Novac reports an unpaid payment as "successful"; we require a
  recorded payment method and only ask Novac once the student has finished paying.
- Fair by design: an unpaid student cannot check in alone, but their rep can still mark them, so
  nobody loses attendance. Attendanz covers Novac's fee, so the student pays exactly the price.
- Planned (awaiting Novac KYC): automatic yearly renewal by card.

## 10. Honest limits (do not hide these, and do not claim more)
- Android only for now. Payments are in test mode. Push notifications and automatic renewal are
  planned, not live. The Bluetooth check-in between two phones in a real lecture room is built
  and tested in software, with field testing still to do: do not quote range or accuracy figures.
- No user numbers exist yet. Do not invent any. Use [X] placeholders for the team to fill.

## 11. Suggested deck (about 14 slides plus the Novac pages)
1 Title and tagline · 2 The problem (with the [X] minutes) · 3 Why hardware and manual fixes
fail · 4 Our idea: two questions · 5 How it works (4 steps) · 6 Security layers · 7 Strengths
over hardware (comparison table) · 8 Strengths over manual modes, and accountable manual mode ·
9 Student features · 10 Rep and register features · 11 Reliability: offline, review, 450+ tests ·
12 **Novac: the experience** · 13 **Novac: how a payment is trusted** · 14 Campus impact ·
15 Live demo and try-it (download QR, demo class) · 16 Roadmap and close.
Put a clear call to action on the last slide: scan, tap **Try the demo class**.

## 12. Look and tone
Warm paper background #F0EFEA, ink black #15151A, one orange #F05A22. Titles in Bricolage
Grotesque, text in IBM Plex Sans, figures in IBM Plex Mono. Logo: a ring open at one corner, an
orange square in the middle and an orange dot in the gap. Confident, plain words, short
sentences, no jargon. Use real app screenshots (the team will supply them). 16:9. Add speaker
notes for each slide. Ask the team before inventing any fact.
