# Phase 3 on two real phones

What this covers: what the automated tests cannot reach in Phase 3.

- Whether the phones' own speakers and microphones can carry the sound code, and how far.
- Sound against walls, noise and the audible fallback.
- The camera scanning the QR code.
- The Test tier (Bluetooth and sound both needed).
- Being asked to agree again to the new consent text.
- Starting a planned lecture with no internet, and the server being told later.

Time needed: about 2 hours. Tests 2 to 5 take the longest and are the ones that matter
most: **nobody knows yet whether near-ultrasound works on the phones students really
own.** Write down every phone's make, model and Android version.

Do the Phase 2 guide first: this one assumes both phones are signed in, phone B is bound
(test 3 there), and the class, course CSC401 and a lecture exist
([phase-2-two-phones.md](phase-2-two-phones.md), setup S1 to S6 and tests 1 to 8).

**Phone A** is the class rep's: it broadcasts, plays the sound and shows the QR code.
**Phone B** is a classmate's: it listens, scans and checks in.

---

## Setup

1. Update the backend and reinstall the app on both phones:

   ```bash
   cd backend
   uv run alembic upgrade head
   uv run uvicorn attendanz.main:app --port 8000     # leave running
   cd ../android && ./gradlew :app:installDebug
   ```
   Run the `adb reverse tcp:8000 tcp:8000` lines from Phase 2 setup S4 again.
2. Make a lecture that is on **now**, so Start works: in the app on phone A, Manage class →
   the course → add an extra lecture today from 15 minutes ago until 2 hours ahead
   (or edit the weekly slot). The rep's home screen must show it under "Today's lectures
   to run".
3. For test 12 you also need a lecture **later today** (starting more than 15 minutes
   from now, within 24 hours).

---

## Tests

For each test write **pass**, **fail** or **odd** in the table at the end, with notes.

### 1. Consent asked again

Phone B was signed in before this version, so it agreed to the old text.

1. Make the database say so (made-up address; adjust to B's account):
   ```bash
   psql "$ATTENDANZ_DATABASE_URL" -c \
     "update users set consent_version='old' where email='a.bello.csc2021045@student.oauife.edu.ng'"
   ```
2. On phone B, close the app completely (swipe it away from recent apps) and open it again.
   The app asks the server for the consent state each time it starts.

Expect: under Check in, a box "The consent text changed" with the sound and camera
paragraph and an **Agree** button (disabled until the box is ticked). The **Listen for
sound** and **Scan QR code** buttons are not there. **Find my class** (Bluetooth) still
works. After **Agree** the two buttons appear and stay after restarting the app.

Also: sign out and in with a brand new account; the first-time consent text includes the
"Sound and camera" paragraph.

### 2. Sound at one metre

1. On A: pick **Lecture**, sound **Near-ultrasound**, and start the session for the lecture
   now. Turn the media volume all the way up.
2. Put the phones about 1 m apart, speakers and microphones free (not in a pocket).
3. On B: **Listen for sound**. Allow the microphone when asked.

Expect: within about 5 to 15 seconds B lists the course with "sound" (and "Bluetooth +
sound" if Bluetooth is also heard). Tap **Check in** → fingerprint → "checked in".
Write down how many seconds it took.

If nothing is heard after a minute, that is an important result: note both phones' models,
then do test 4.

### 3. How far does the sound go

Both phones need the same version of the app. On A, turn the media volume all the way up
(the session card warns if it is not). On B, use **Sound test** at the bottom of the home
screen (testing builds): it shows, for each band, whether a message was read, how clearly
the start of one is heard (needs 50%) and how loud it is (-30 dB is louder than -60 dB). A
message takes 5 seconds, so give each position at least 15 seconds.

Repeat test 2 at 3 m, 6 m and 10 m (a lecture room is 10 to 20 m). At each distance try:

- phones on a desk, speakers facing each other;
- B in a pocket or bag;
- people talking and chairs scraping.

Write down the farthest distance that worked each way, for near-ultrasound.

### 4. Audible fallback

On A's live card choose sound **Audible** (the change applies at once). Repeat tests 2 and
3. Expect a soft chirping you can hear. Note the farthest distance, and whether the
chirping is too annoying to use in a lecture.

### 5. The next room

1. A in one room, sound on, door closed. B in the room next door (or outside, behind a wall).
2. On B: **Listen for sound** and also **Find my class** (Bluetooth).

Expect: sound is **not** heard through the wall (or much more weakly than in the room);
Bluetooth may be heard. This is the whole reason for the sound token. Note what each
signal did through a closed door, and through an open door.

### 6. Swap the phones

Make phone B an assistant rep (Manage class → add assistant, by B's email), then run test 2
with B broadcasting and A listening. Expect the same. If one phone cannot play or hear
near-ultrasound, you will see it here: note which combinations work.

### 7. QR code

1. On A: **Show QR code (last resort)**. The screen goes bright and stays on; the code
   changes about every 15 seconds.
2. On B: **Scan QR code**, allow the camera, point it at A's screen at 30 cm, then at 1 m.
   Try in dim light and in strong light.

Expect: B returns to the home screen and lists the course with "QR code". **Check in** →
"recorded, to be reviewed" (a QR-only check-in scores 60 and goes to a person to review).
Note the distance and light that worked.

Also: scan any other QR code (for example a website's). Expect "That is not an Attendanz
code." and no check-in.

Optional: take a screenshot of A's QR code, wait two minutes, then scan the screenshot
(from another screen). Expect the check-in to be recorded for review, with `stale_token` in
the backend log line.

### 8. Test tier

1. On A: end the session, choose **Test**. Sound **Off** is greyed out ("Not for a Test").
   Start it.
2. On B: **Find my class** only (Bluetooth). B lists the course with a red warning "A test
   needs Bluetooth and sound both heard" and the button says **Check in anyway**. Do not
   tap it yet.
3. On B: **Listen for sound**. When both are heard the warning goes and the button says
   **Check in**.
4. Check in. Expect "checked in" (score 100) if this phone's key checks out. Then end the
   session and repeat with **Check in anyway** (Bluetooth only) from a second account if you
   have one: expect "recorded, to be reviewed" and `missing_required_signal` in the log.

### 9. Permission refused

Revoke the microphone permission for Attendanz on B (Settings → Apps → Attendanz →
Permissions), tap **Listen for sound** and deny. Expect: the message "Without the microphone
permission only Bluetooth and QR work", and Bluetooth check-ins still work. Do the same for
the camera and **Scan QR code**.

### 10. Sound for a long session

On A: start a session with sound on, then turn the screen off and leave it 10 minutes (and
once on a phone with an aggressive battery saver, e.g. Tecno, Infinix, Xiaomi, Huawei:
put Attendanz under battery "restricted" and try). On B after 10 minutes: **Listen for
sound**. Expect the sound is still heard (the app keeps playing as a media-playback
service). Write down any phone that stops.

### 11. Starting with no internet

1. On A (online): open the app and wait for the home screen to load. Expect a section **Ready
   to start with no internet** listing the lecture that is on now (and the later one),
   saying a session started that way is always a Lecture.
2. Make A offline: turn off Wi-Fi and mobile data, and run
   `adb -s <serial-of-A> reverse --remove tcp:8000`. Leave Bluetooth on. Phone B stays
   online, with the backend running.
3. On A: leave and reopen the app (or tap refresh). The section is now titled **No internet:
   start from what was downloaded**, with **Start (no internet)** on the lecture now.
   Tap it, allow Bluetooth if asked.
4. Expect: "Started with no internet, as a Lecture. The server is told when you are back
   online." and the broadcast card. (If you picked Test beforehand, the message adds that a
   Test needs the internet to start.)
5. On B (online): **Find my class** → the course shows up → **Check in**. Expect "checked
   in" (the server already knows the session).
6. On A: switch Wi-Fi and data back on and run `adb ... reverse tcp:8000 tcp:8000`. Open the
   app. Expect within a minute: the backend log shows `offline session reported`, A's card
   shows "Checked in so far: 1", and **End session** works. The first time you do this, also
   try **Stop on this phone** then **Broadcast here** while still offline: it should carry on
   from the stored details.
7. The later lecture (not yet within 15 minutes of its start) shows "Too early: you can
   start 15 minutes before the lecture" instead of a Start button while A is offline.

### 12. Lecture cancelled while the rep is offline (optional)

1. A online; open the app so the later lecture is downloaded. Then make A offline as in test 11.
2. On the server, cancel that lecture (as the rep, from phone B made an assistant, or with
   curl on `/lectures/{id}/cancel`).
3. Wait until the lecture is within 15 minutes of its start, and on A tap **Start (no
   internet)**. Make B check in.
4. Expect: B's check-in is recorded for review (not rejected); the backend log says
   `flags=lecture_cancelled` (plus `window_outside_session` if the session was retired).
   When A is back online its report is refused (409) and the stored copy disappears.

### 13. Signing out removes the downloads

On A: sign out, sign in again as the same rep. Before the home screen refreshes, the **Ready
to start with no internet** section should not show the old copies, and after refresh shows
fresh ones.

---

## Results

| # | Test | Phone A | Phone B | Result | Notes |
|---|---|---|---|---|---|
| 1 | Consent asked again | | | | |
| 2 | Sound at 1 m | | | | seconds to hear: |
| 3 | Sound distance, near-ultrasound | | | | farthest (m): |
| 4 | Audible fallback | | | | farthest (m): |
| 5 | Next room | | | | |
| 6 | Phones swapped | | | | |
| 7 | QR code | | | | |
| 8 | Test tier | | | | |
| 9 | Permission refused | | | | |
| 10 | Sound for a long session | | | | |
| 11 | Start with no internet | | | | |
| 12 | Cancelled lecture, rep offline | | | | |
| 13 | Sign-out | | | | |

Not covered here, and still untested on hardware: a hall-sized room with the phone
connected to the hall's loudspeakers, children's and elderly people's hearing of
near-ultrasound, and the Room database upgrade from the Phase 2 version (install the old
build, queue a check-in, then install this one over it: the queued check-in must survive).
