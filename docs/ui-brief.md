# Attendanz: interface brief for a redesign

You are redesigning the user interface of an existing Android app. This document describes
what the app does, who uses it, every screen and control it has today, how it looks today,
and what must not change. The logic works; the interface is what we want reinvented. Take a
strong point of view. Nothing visual below is sacred except where marked **Keep**.

## 1. The product in one paragraph

**Attendanz** takes attendance in university lectures using only phones. A **class rep**
starts a session on their phone; it broadcasts a rotating code by Bluetooth, an inaudible
sound and a QR code. Students open the app in the lecture room, it hears the code, they
confirm with their fingerprint, and they are marked present. Doubtful check-ins (a new phone,
a test, a missing signal) go to the rep, who compares a selfie with the student's photo and
taps Match, No match or Unsure. Reps can print or share a register as PDF or CSV, and copy a
list of who hasn't checked in to paste into WhatsApp. Built first for Obafemi Awolowo
University (Nigeria), where classes are 50 to 300 students and phones are mostly budget
Android (Tecno, Infinix, Samsung A-series), often on poor data.

## 2. Who uses it

| Person | What they do | How they feel |
|---|---|---|
| **Student** (most users) | Checks in, sees their lectures and history, adds a photo, takes a selfie when asked | In a hurry at the start of a lecture, standing, one hand, bright light |
| **Class rep** (one per class) | Runs the class: timetable, courses, starts sessions, reviews doubtful check-ins, prints registers, nags the missing | Responsible, time-pressured, wants control |
| **Assistant rep** | Same as the rep except appointing assistants | Same |

Language: plain English, short sentences, no jargon. Times are Nigerian time (WAT).
Students are young and phone-fluent; many have little data, so nothing should feel heavy.

## 3. Hard constraints

- **Native Android**, Jetpack Compose with Material 3, minSdk 26, edge-to-edge (content
  draws behind the status and navigation bars and pads itself clear of them).
- **No new libraries** without asking (current extras: CameraX, ZXing, Room). Icons are
  hand-drawn vector drawables (`res/drawable/ic_*.xml`, stroke-style, 24dp).
- **Dark mode** must work. **Respect "remove animations"** (a `LocalReducedMotion` flag
  exists; every animation checks it).
- **Touch targets** at least 48dp. Text at least 13sp. Contrast AA.
- Works on small phones (360 x 640dp) and with large font settings.
- The app must stay usable **offline**: some screens show an "offline" state.
- Never show email addresses where a name and matric number will do (privacy).
- **Keep** all behaviour and wording that carries meaning (reasons, warnings, consent text).
  You may reword for clarity and tone, not change what is promised.

## 4. Information architecture today

```
Sign in  ->  (consent, first time)  ->  Main shell
Main shell: top bar  +  4 tabs in a floating island  +  (reps) floating "Start session"
  Tabs:  Home | Timetable | Class | Activity
  Top bar: title (greeting on Home)  ............  Settings (round button, top right)
Full pages opened from the shell (each has a round Back button + title):
  Settings, Class management, Course management, Attendance register, Review,
  Your photo / Selfie (camera), Scan QR (camera), Show QR
Sheets (slide up): Start session, Who's missing
```

Navigation is a single `page` string plus a `tab`; there is no navigation library. Back
returns to the previous page; from any non-Home tab, Back goes to Home.

## 5. Every screen, control and state

### 5.1 Sign in
Brand mark (a dot sending out rings), title "Attendanz", "Sign in with your school email. We
send you a 6-digit code."
- Field **School email**; button **Send code**.
- After sending: field **6-digit code**, buttons **Sign in** (or **Agree and sign in** on a
  first sign-in), **Change email**, **Send a new code**.
- First sign-in only: a **consent card** "Before you start" with three paragraphs (data kept;
  sound and camera; photos of your face) and a checkbox "I agree to Attendanz keeping this
  data". Long text; must stay readable and complete.
- States: busy (spinner), error (red panel). Testing builds also show a **Server address**
  card with a field and button "Use this address" (not in release builds; style it as a
  clearly separate developer tool).

### 5.2 Main shell
- **Top bar** (fixed, clear of the camera cutout): title; on Home the title is "Good evening,
  Edet" with a subtitle "EEG 2025 · EEG/2025/045". Round **Settings** button at the right.
- **Floating island** (bottom centre): four icon + label items: Home, Timetable, Class,
  Activity. The selected item has a highlight that moves like a drop of liquid.
- **Start session** button (reps and assistants only): floating bottom right, above the
  island. Label "Start session"; while a session is live it turns green and reads "Live
  session" with a pulsing dot.
- Content of each tab scrolls under the top bar and above the island.

### 5.3 Home tab
For **students**:
1. (If this phone is not set up) the **This phone** card, see 5.8.
2. **Check in card**, the most important thing in the app:
   - Title "Check in"; if the phone isn't set up it says so instead.
   - A big round **Find my class** button (becomes **Stop** while scanning). While listening,
     rings pulse out from it. Caption: "Tap when you are in the lecture room." / "Looking for
     your class over Bluetooth…" / "Listening for the sound code. Nothing is recorded."
   - Two secondary buttons: **Listen for sound**, **Scan QR** (and **Stop sound** while on).
   - Hint "A test needs both Bluetooth and sound. Tap Listen for sound too." when relevant.
   - If the privacy text changed: a **re-consent** block with checkbox and **Agree**.
   - **Found classes**: one row per class heard: course label, what was heard ("strong
     signal · Bluetooth + sound"), and a full-width **Check in** button ("Check in anyway" with
     a red warning if a test lacks a required signal).
   - "Nothing heard yet. Stay in the room; the class rep's phone must be taking attendance."
   - "2 check-in(s) waiting to send…" with **Send now**.
   - **Result animation** after checking in: a disc springs in, rings burst, a tick draws
     itself (accepted, green), a clock hand (recorded for review, amber; or saved offline,
     blue), a cross (refused, red). Title ("You're checked in", "Recorded", "Saved on this
     phone", "Not recorded") plus one explanatory sentence. A short vibration on success.
   - Error panel when something fails.
3. **Next lecture / Happening now**: a card with start time, day, course code and title,
   venue, an "Open" pill when attendance is open.
4. **Add your photo** tile (only if no approved photo).

For **reps** additionally, at the top of Home: the **live session card** (5.6) when this
phone is running a session, and a highlighted **Review** tile ("3 waiting for you") when
something needs review.

### 5.4 Timetable tab
Lectures this week, one card per day ("Today", "Fri 11 Dec"). Each row: start and end time
in a column, course code, title and venue, and a pill ("Open" green, "Cancelled" red).
Empty state: "Nothing planned. Your class rep sets the timetable." Quiet **Refresh** button.

### 5.5 Class tab
- **Reps**: the live session card (if any); two tiles **Attendance** ("Who came, and CSV
  files") and **Review** ("3 waiting" / "Nothing waiting").
- **Class card** (everyone): the class name and role ("You are the class rep." / "Class rep:
  Ada"). Reps get **Manage class**; students get a small "I have a class rep code" form.
  If the class isn't set up: "Your class rep has not set up your class yet…" + Refresh.

### 5.6 Reps: the live session card
A solid blue card: "Taking attendance", the course, and in the middle a **big number** (how
many have checked in, rolling up as students arrive) inside pulsing rings, "checked in".
Below: "12 not checked in yet" (or "Everyone has checked in."), the instruction "Keep this
phone in the room with Bluetooth on. Code 1a2b3c4d, changes in 9 s." and the kind of
session ("Lecture, with near-ultrasound sound"). Buttons: **End session**, **Show QR code**,
**Who's missing**. Error panels for Bluetooth/speaker/low-volume problems.
Under it a **Session settings** card: sound choice, and "Stop broadcasting on this phone only".

**Who's missing** opens a sheet: "Not checked in yet", "12 of 58. This list updates by
itself while it is open.", buttons **Copy for WhatsApp** (turns to "Copied") and **Share**,
and a numbered list of name + matric number. The copied text is a WhatsApp message:
bold course name, date and time, "Not checked in yet (12 of 58):", numbered lines, and
"Please open Attendanz and check in." No emails.

### 5.7 Start session sheet (reps)
Title "Start a session" (or "Your session" if live). Contents, top to bottom:
1. Live card if any, or a "Starting…" card with progress and **Cancel**.
2. **Next session**: kind (radio list): Lecture ("Bluetooth, sound or QR."), Tutorial ("Like a
   lecture, and a fifth of students take a selfie."), Test ("Needs Bluetooth, sound and a
   selfie from everyone; sound is always on."); then **Sound** (radio list): Off,
   Near-ultrasound (barely audible), Audible chirping, with an explanatory paragraph.
3. **Today's lectures to run**: each lecture (time range, course, venue, title) with
   **Start**, or "Live, broadcasting from this phone", or **Broadcast here** + **End**,
   "Attendance taken", "Cancelled", "Over, no attendance taken".
4. **Ready to start with no internet** (lectures downloaded for the next 24 h): **Start (no
   internet)**; and when offline "No internet: start from what was downloaded".
5. **Without the timetable**: live unscheduled sessions, and **Start a session not on the
   timetable** which reveals a course list each with **Start**.
Starting a session closes the sheet; the button turns green.

### 5.8 Settings (page)
Cards: **Your account** (name with **Change name**, email, matric number); **This phone**;
**Your photo**; testing-only **Server address** and **Sound test**; **Sign out**.
- **This phone** states: loading; "Set up this phone to check in. It creates a key in the
  phone's secure hardware that only your fingerprint can use." + **Set up this phone**;
  "key was wiped" + **Set up again**; "Another phone is now your check-in phone" + **Use this
  phone**; "Ready: check-ins need your fingerprint."; "This phone is new to your account…
  selfie"; bullet reasons for reviewed phones; "Offline: could not confirm". Fingerprint
  missing: "Add a fingerprint to this phone first" + **Open settings**.
- **Your photo** states: none / pending ("Waiting for your class rep") / approved / rejected;
  buttons **Take photo**, **Take a new one**, **Delete my photo**.

### 5.9 Class management (reps; page)
Cards: **Name** (field, **Save name**); **Department** (full name for printed PDFs, **Save
department**); **Semester** (two date buttons, **Save semester**); **Courses** (list with
**Open**; fields code and title, **Add course**); **Assistant reps** (list with **Remove**;
email field, **Make assistant**, rep only); **Members** (everyone in the class with roles).

### 5.10 Course management (reps; page)
Cards: **Course** (code, title, **Save**); **Weekly timetable** (rows "Mon 10:00–12:00 ·
LT1" with **Edit**, **Delete**; **Add a weekly lecture** opens a form: weekday chips Mon–Sun,
Starts and Ends time fields, Venue, **Save**/**Cancel**); **Coming lectures** (day label,
lecture line, **Cancel this lecture** / **Undo cancel** / "Attendance taken"; **Add an extra
lecture** form with a date picker, times, venue); **Students** (count, each "matric · name ·
carry-over" with **Remove**; a multi-line email field and **Add n student(s)** for carry-overs).

### 5.11 Attendance register (reps; page, three levels)
1. Courses list. 2. A course: **Whole course** card (chips **Every class** / **This month**,
checkboxes "Add a sheet for every class" and "List absent students on those sheets",
buttons **Save PDF**, **Share**, **Print**, link "Save as CSV for a spreadsheet"), then a
**Classes** list (date, "42 present · 3 to review"). 3. One class: "Not checked in (n of m)"
with **Copy for WhatsApp** and **Share**; option "List absent students in the PDF", the PDF
buttons again, and the **register**: each student's matric number and name with a status
pill (Present green, To be reviewed amber, Not accepted red, Absent grey) and, for amber or
red, the reasons in plain words.

### 5.12 Review (reps; page)
One item at a time with "n more after this". Two kinds:
- **New photo to approve**: name, matric number, the photo, "Approve only if this is clearly
  the person named, taken live (not a picture of a picture)." **Approve** / **Reject**.
- **A check-in**: course and time, name, matric number, bullet reasons ("A new phone, not yet
  confirmed", "Selfie to check"), side by side "Their photo" and "Selfie now", the gesture
  they were asked for ("They were asked to: hold up two fingers"), buttons **Match**, **No
  match**, **Unsure** (Match is disabled until the selfie has loaded) and "Match counts them
  present. No match does not."
- Empty: "Nothing is waiting for you. Your own check-ins and photo go to another rep."

### 5.13 Camera pages
- **Selfie / Your photo**: instruction on top (e.g. "Hold up two fingers, facing the
  camera."), a front-camera preview (3:4), **Take photo**; after: the photo with **Use this
  photo** / **Take again**; and for a check-in selfie a text button "Check in without a photo
  (a person will review it)". Camera permission prompt state.
- **Scan QR**: back-camera preview, text "Point the camera at the code on the class rep's
  phone. Nothing is saved or sent." and "That is not an Attendanz code."
- **Show QR** (reps): the live QR code full width on white (screen forced to full brightness
  and kept awake), explanation, "Session code 1a2b3c4d".

### 5.14 Activity tab
"Your recent check-ins": each with a coloured dot (green accepted, amber to review, blue
waiting to send, red refused), course, time and a plain status ("checked in", "recorded, to
be reviewed", "waiting to send (must reach the server within 24 h of the class)"). Empty
state text.

### 5.15 System moments
Permission prompts (Bluetooth, microphone, camera, notifications), the fingerprint prompt,
the Android share sheet, print dialog and file picker, a foreground-service notification
while a session broadcasts. You cannot restyle the system ones; design the screens around them.

## 6. The current look (so you know what to beat)

- **Palette**: white cards on pale blue (#F3F6FC); cobalt blue **#2251CC** for actions;
  deep blue #16388F; sky #DCE6FF; navy ink #0F1E3D; slate text #4A5878; hairline #D7DFEF;
  success green #1F8A5B; waiting amber #B86E00; error red #C2362B. Dark mode: page #0B1426,
  cards #121E36, primary #8EADFF.
- **Type**: the phone's default sans, bold tight headings (32/26/22sp), 17sp card titles,
  body 14 to 16sp, 13sp hints. No custom font.
- **Shape**: cards 24dp radius with a 1dp hairline and no shadow; buttons 16dp; pills fully
  round; the check-in card 28dp. Everything is a stack of cards in one scrolling column.
- **Background**: faint concentric rings from the top-right corner and a soft blue glow.
- **Motion**: buttons shrink to 95% and spring back when pressed; the island highlight
  stretches like a liquid drop between tabs; tabs slide 1/8 of a width and fade; the check-in
  result animation; the radar button's pulsing rings; a rolling number on the live card.
- **Glass**: the island and the top-right buttons are translucent white with a bright rim and
  a soft blue shadow (no real blur; a blur library may be added if you justify it).

## 7. What is weak now (your starting list)

1. Every screen is a vertical pile of similar white cards; hierarchy is flat and the check-in
   moment, the app's whole reason to exist, shares a screen with admin settings.
2. Management pages (class, course, register) are long forms with no grouping or progress.
3. Reps and students see the same shell although their jobs differ completely.
4. The island and the Start session button compete in the bottom right corner.
5. Empty, loading and offline states are plain text; there is almost no illustration or
   personality. The brand is a dot and rings.
6. Dense explanatory paragraphs (consent, device states) are hard to scan.
7. The system has real states with real meaning (accepted, to review, refused, waiting to
   send, offline) that deserve a consistent visual language.

## 8. What to deliver

1. A short **design rationale**: the idea, the audience it serves, three adjectives.
2. **Design tokens**: colours (light and dark, with hex and roles), type scale and font
   choice, spacing, radii, elevation, motion durations and easing.
3. **Screen designs** for every screen in section 5, including empty, loading, error, offline
   and long-content states, at 360dp wide. Wireframes or images are fine; for the hero
   moments (check-in card and result, live session card, review, the island) give detail.
4. **Component list**: buttons (primary, secondary, quiet, destructive, on-colour), pills,
   cards, rows, sheets, the island, the radar button, text fields, chips.
5. **Motion notes**: what moves, why, how long, and the reduced-motion alternative.
6. If you can: **Jetpack Compose code** for the tokens (a `Theme.kt`) and the hero
   components, in the existing structure (`ui/Theme.kt`, `ui/AppShell.kt`).

Ask before adding libraries or changing what a screen does. Do not invent features.
