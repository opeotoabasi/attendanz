# Phase 2 on two real phones

What this covers: everything in Phase 2 that the automated tests cannot reach.

- The Bluetooth broadcast and scan.
- The phone's secure hardware key and its attestation.
- The fingerprint prompt.
- Key loss when fingerprints change.
- The offline queue on a real phone.
- Phone makers' battery savers.

Time needed: about 2 hours the first time, then about 45 minutes. The long part is
test 14 (a broadcast left running for 50 minutes).

**Phone A** runs the session and broadcasts. It is signed in as a class rep, because staff
sign-in is switched off for now. **Phone B** is the student's phone
(scans and checks in). If you have only one phone with a fingerprint sensor, make it
phone B.

---

## Setup

### S1. What you need

- Two Android phones, Android 8.0 or newer, with Bluetooth. Write down each phone's make,
  model and Android version (Settings → About phone).
- A laptop with the repo, Postgres and the Android SDK (see `backend/README.md` and
  `android/README.md`).
- USB cables for both phones, plugged in at the same time. If the laptop has only one
  free port, use a USB hub, or connect one phone over Wireless debugging
  (Android 11+, Settings → Developer options → Wireless debugging).
- **Both phones need Wi-Fi or mobile data switched on**, even though the app reaches the
  server through the USB cable. The app treats a phone without internet as offline and
  queues its check-ins (that is what test 8 relies on).
- Optional but useful: the free **nRF Connect** app (Nordic Semiconductor) on phone B, to
  see the raw Bluetooth advert.

On both phones: Settings → About phone → tap "Build number" 7 times, then
Developer options → turn on **USB debugging**.

### S2. Can phone A broadcast?

Some cheap phones can scan Bluetooth but not broadcast. Check before anything else:

1. In nRF Connect on phone A: open the **Advertiser** tab and add an advertising packet.
   If it says advertising is not supported, phone A cannot run sessions. Swap
   the phones, or borrow another.
2. Without nRF Connect: the app itself says "This phone cannot broadcast over Bluetooth"
   in test 3.

### S3. Start the backend on the laptop

```bash
cd backend
uv run alembic upgrade head
uv run uvicorn attendanz.main:app --port 8000
```

Keep this terminal visible. Sign-in codes are printed in it (development settings
only), and so is one line per check-in:

```
[dev mailer] sign-in code for c.obi.csc2021001@student.oauife.edu.ng: 123456
... checkin stored status=accepted score=100 offline=False flags=- ...
```

### S4. Install the app and connect both phones to the laptop

```bash
adb devices                                   # both phones listed as "device"
cd android
./gradlew :app:installDebug                   # installs on every connected phone
adb -s <serial-of-A> reverse tcp:8000 tcp:8000
adb -s <serial-of-B> reverse tcp:8000 tcp:8000
```

Run the `adb reverse` commands again whenever a phone is unplugged or restarted.

### S5. Test accounts

No real email is sent in development, so any address in OAU's student format works.
Use made-up ones, not real students' addresses.

| Who | Email | Matric number |
|---|---|---|
| Class rep (phone A) | `c.obi.csc2021001@student.oauife.edu.ng` | CSC/2021/001 |
| Student (phone B) | `a.bello.csc2021045@student.oauife.edu.ng` | CSC/2021/045 |

Each address can request 5 codes per 15 minutes.

### S6. Create a course and enrol the student

The app has no screen for this yet, so use the API page on the laptop:
http://127.0.0.1:8000/docs. For each step, open the endpoint, click
**Try it out**, fill in the body and click **Execute**.

1. `POST /auth/request-code` with `{"email": "c.obi.csc2021001@student.oauife.edu.ng"}`.
   Read the code in the backend terminal.
2. `POST /auth/verify-code` with
   `{"email": "c.obi.csc2021001@student.oauife.edu.ng", "code": "<code>", "consent": true}`.
   Copy the `access_token` from the response.
3. Click **Authorize** (top right), paste the token and click Authorize. The token lasts
   15 minutes; after that, repeat steps 1–3.
4. `POST /courses` with `{"code": "CSC401", "title": "Test course"}`. Copy the `id`.
   The response shows `"my_role": "class_rep"` and `"confirmed": false`: with no lecturer
   to confirm the rep, sessions are marked unconfirmed. That is expected for now.
5. `POST /courses/{id}/enrolments` with that id and
   `{"students": [{"email": "a.bello.csc2021045@student.oauife.edu.ng"}]}`.
   Expect `"added": 1`.

---

## Tests

For each test, write the result in the table at the end: **pass**, **fail** or
**odd**. Add a note, and a screenshot if it helps.

### 1. Sign-in and consent

On phone A:

1. Open Attendanz. Enter `c.obi.csc2021001@student.oauife.edu.ng`, then tap **Send code**.
2. Type the code from the backend terminal.

Expect: the consent text, then **Agree and sign in**, then the home screen. "Courses you
run" lists CSC401. Phone A also shows the student parts (Check in, This phone), because a
class rep is a student too: ignore them on phone A.

On phone B:

1. Sign in as the student.
2. Type a wrong code once.

Expect:
- The wrong code gives a clear error.
- The right code shows the consent text, listing what is kept.
- The home screen shows "Bello" (the name suggested from the email) and "Matric number:
  CSC/2021/045".
- **Change name** → type "Adaeze Bello" → **Save**: the new name shows, and stays after
  closing and reopening the app.

Also try: on phone B, sign out, then sign in again. Expect no consent screen the second
time.

### 2. Set up phone B (secure key and attestation)

This is the first time real secure hardware and Google's attestation chain meet the
server. **Record the outcome whatever it is.**

1. On phone B, under "This phone", tap **Set up this phone**.
2. If it says "Add a fingerprint to this phone first", add one in Settings, then tap
   **I've added one**.

Expect:
- "Ready: check-ins need your fingerprint." with **no** bullet points under it.
- In the backend terminal, a line like
  `device bound ... status=active level=tee flags=- reason=-`. The level may be
  `strongbox` instead of `tee`.

Record the `level`, `flags` and `reason` from that line.

If any flag appears (bullet points on the phone, or `flags=` not `-` in the terminal), the
server could not confirm the key. The phone still works, but its check-ins go to review.
Note the phone model and the `reason`, and keep the chain for debugging:

```bash
psql -h localhost -U attendanz attendanz_dev \
    -c "select attestation from devices order by created_at desc limit 1" > chain.txt
```

(Use the host, user and database name from your `ATTENDANZ_DATABASE_URL`.)

The chain identifies the phone model and its software. Do not share it outside the
project, and delete `chain.txt` when you are done.

### 3. Lecturer starts a session (broadcast)

1. On phone A, tap **Start session** for CSC401.
2. Allow **Nearby devices**, and allow **Notifications** (Android 13+). On Android 11 and
   older, allow Location instead.

Expect:
- A card: "Broadcasting. Keep this phone in the room, with Bluetooth on."
- "Session code xxxxxxxx · next code in N s", counting down from 15 and starting again.
- "Checked in so far: 0".
- "Unconfirmed session: the lecturer has not confirmed you as class rep yet." (expected
  while there are no lecturer accounts).
- A notification "Taking attendance · Broadcasting for CSC401 …". On Android 13 and
  older it cannot be swiped away. On Android 14+ it can, and the broadcast must carry on
  regardless: check that.

With nRF Connect on phone B (Scanner tab), check the advert itself:
- An unnamed device whose manufacturer data shows company `0xFFFF` and 17 bytes
  starting `0x02`.
- Bytes 2–5 equal the session code.
- The rest changes every 15 seconds.

### 4. Student checks in (online)

1. On phone B, tap **Find my class**. Allow **Nearby devices** (on Android 11 and older:
   Location, which must also be switched on).
2. "Class nearby (code xxxxxxxx)" appears. Check that the code matches phone A's code.
3. Tap **Check in** and touch the fingerprint sensor.

Expect:
- "Checked in." on phone B.
- The terminal shows `status=accepted score=100 offline=False flags=-`.
- Phone A's "Checked in so far" becomes 1 within about 10 seconds.
- Phone B's "Your recent check-ins" shows "checked in".

Record how long it takes from tapping Find my class to seeing the class.

### 5. Cancel, wrong finger, check in twice

1. Tap **Check in** again, then tap **Cancel** in the fingerprint prompt.
   Expect "Check-in cancelled." and nothing new in the terminal.
2. Tap **Check in** again, and use a finger that is not enrolled a few times.
   Expect Android's own "not recognised" message. After too many tries, expect
   "Too many tries. Unlock your phone, then try again."
3. Check in successfully a second time. Expect "Not recorded: …" with the reason
   already checked in, and `already_checked_in` in the terminal.

### 6. Range and the room next door

Move phone B away from phone A in steps: same room 10 m, through one wall, two walls,
another floor. At each spot, tap Find my class and note whether the class is heard.

This is data for later, not pass or fail. It tells us how far the broadcast reaches
beyond the room, which decides when the audio token (Phase 3) is needed.

### 7. Wrong clock on the student's phone

1. On phone B: Settings → Date & time → turn off automatic time, and set the clock 10
   minutes ahead. Restart Attendanz.
2. Check in to a new session: end the old session on phone A, start a new one, check in.

Expect `status=accepted` with no `client_time_mismatch` or `stale_token` flag. The app
corrects its clock from the server.

Repeat with the clock 1 day behind.

**Turn automatic time back on afterwards.**

### 8. Offline check-in, sent later

1. Start a new session on phone A.
2. On phone B, turn off Wi-Fi and mobile data. Leave Bluetooth on, and keep the USB cable
   plugged in.
3. Find my class, then Check in.
   Expect "Saved on this phone. It is sent when you are back online; that must be within
   24 hours of the class." The history shows "waiting to send".
4. Wait at least 1 minute. Then swipe Attendanz away from the recent apps.
5. Turn Wi-Fi back on. Do not open the app.

Expect:
- Within about a minute, a check-in line in the terminal with `offline=True score=80`
  and `status=accepted`.
- Opening the app, the history shows "checked in".

If it does not arrive within 5 minutes, open the app and tap **Send now**. Note that the
automatic send failed.

Variant: unplug phone B's USB cable (Wi-Fi on), then check in. Expect, within 8 seconds,
"The server did not answer in time, so it is saved on this phone and sent later." Plug the cable back in, then run `adb reverse`.
Expect the check-in to go after **Send now**, or by itself within about 15 minutes
(WorkManager retries with growing waits).

### 9. Fingerprint change wipes the key

1. On phone B, add a new fingerprint in Settings (or remove one).
2. Open Attendanz (swipe it away from recent apps first, so it starts afresh).

Expect "This phone" to show "This phone's check-in key was wiped, usually because its
fingerprints changed." with a **Set up again** button. "Check in" says to set up the phone
first.

Variant: change the fingerprints while Attendanz is open on the check-in screen, then come
back and tap Check in on a heard class. Expect "This phone's key was wiped (fingerprints
changed?). Set up this phone again." and the **Set up again** button.

3. Tap **Set up again**. Expect "This phone replaced your previous one. A person reviews
   your check-ins until you are re-verified." The terminal shows
   `status=pending_reverification`.
4. Check in. Expect "Recorded. A person will review this check-in." The terminal shows
   `status=pending_review` with `device_pending_reverification`.

### 10. Bluetooth off and permission refused

1. On phone B, turn Bluetooth off, then tap Find my class. Expect "Turn on Bluetooth."
2. Settings → Apps → Attendanz → Permissions → set Nearby devices to Don't allow. Tap Find
   my class. Expect the permission request again. Refuse it. Expect "Attendanz needs the
   Bluetooth ("Nearby devices") permission."
3. On phone A, while it is broadcasting, turn Bluetooth off.
   Expect, within about 2 seconds: "Not broadcasting: Turn on Bluetooth." in red, with the
   session code still shown. Phone B stops hearing the class.
4. Turn Bluetooth back on. Expect the red line to go within about 2 seconds, and phone B to
   hear the class again (same session code).
5. Turn Bluetooth off and on again quickly (within 2 seconds). The app may miss this. If
   phone B then stops hearing the class while phone A says "Broadcasting", note it: tap
   **Stop on this phone**, then **Broadcast here**, to recover.

### 11. Android 11 and older: Location

Only on a phone running Android 8–11. With Location switched off, tap Find my class.
Expect "On this Android version, Bluetooth scanning needs Location switched on. Attendanz
does not read your location." Turn Location on, then the scan works.

### 12. Phones without a trusted fingerprint sensor

If you have one (some cheap phones have only face unlock, which Android does not count as
strong): sign in as the student and set up the phone.

Expect:
- The note "This phone has no fingerprint sensor that Android trusts …".
- After setup, a bullet saying a person reviews check-ins. The terminal shows
  `flags=device_key_not_biometric`.
- Check-ins work, possibly with a face prompt, never a PIN or pattern, and go to
  `pending_review`.

### 13. Stop and resume the broadcast; end the session

1. On phone A, tap **Stop on this phone**. The card goes away. CSC401 now shows
   **Broadcast here** and **End session**.
2. Tap **Broadcast here**. Expect the same session code as before.
3. On phone A, swipe Attendanz away from recent apps. Expect the notification to stay, and
   phone B can still find the class.
4. Tap **End session**. Expect phone B to stop hearing the class within about 15 seconds.

### 14. Long broadcast with the screen off (battery savers)

This matters most on Tecno, Infinix, itel and Xiaomi phones, which stop background work
aggressively.

1. Start a session on phone A, with the battery saver **on** and phone A unplugged from
   the laptop.
2. Lock the screen and leave phone A for 50 minutes.
3. Every 10 minutes, on phone B, tap Find my class, or watch nRF Connect.

Expect: the class is heard every time.

If it stops, note after how long. Then on phone A, find Settings → Battery → Attendanz (on
Xiaomi also "Autostart"). Set it to unrestricted or no restrictions, then repeat. Write down
the exact setting path for each phone make: it goes into the user guide.

Also check: a session left running stops by itself when it reaches its time limit (4 hours
in development). Phone A then shows "The session reached its time limit."

### 15. Privacy checks

1. On phone B: Settings → Apps → Attendanz → Permissions. On Android 12+, expect only
   Nearby devices (and Notifications). There must be **no Location** permission.
2. In the backend terminal output, search for the session's secret, any token or nonce
   values: there must be none. Only the dev sign-in codes are printed, on purpose, and only
   in development.
3. With phone B unplugged, run:

   ```bash
   adb -s <serial-of-B> shell run-as dev.attendanz.app.debug ls files
   ```

   Expect no photos or other unexpected files.

---

## Results

Copy this table into `docs/manual-tests/results/` (see the README there) and fill it in.

Phone A: make, model, Android version:
Phone B: make, model, Android version:
App commit (`git rev-parse --short HEAD`):

| # | Test | Result | Notes |
|---|---|---|---|
| 1 | Sign-in, consent, matric number, change name | | |
| 2 | Set up phone B: level / flags / reason | | |
| 3 | Broadcast; advert seen in nRF Connect | | |
| 4 | Online check-in; seconds until class heard | | |
| 5 | Cancel, wrong finger, twice | | |
| 6 | Range: heard through 1 wall? 2 walls? another floor? | | |
| 7 | Wrong clock (+10 min, −1 day) | | |
| 8 | Offline then synced; automatic send worked? | | |
| 9 | Fingerprint change wipes key | | |
| 10 | Bluetooth off / permission refused; A pauses and resumes | | |
| 11 | Android ≤ 11 Location | | |
| 12 | No trusted fingerprint sensor | | |
| 13 | Stop, resume, end | | |
| 14 | 50 min screen off: still heard? settings needed | | |
| 15 | Privacy checks | | |
