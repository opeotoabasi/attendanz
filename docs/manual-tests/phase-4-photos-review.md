# Phase 4 on two phones: photos, selfies, review and the register

What the automated tests cannot show: the camera, how good the pictures are for judging,
saving a CSV file, and what happens on real phones. **Phone A** is the class rep, **phone B**
an ordinary student (not an assistant). Install the same new app on both, and run the
updated server.

Write down for each test: what you saw, and anything confusing.

## 1. The new consent text
Open the app on both. Under **Check in** it says the consent text changed. Read it, tick,
**Agree**. Expect: **Listen for sound** and **Scan QR code** come back, and **Your photo**
lets you take a picture.

## 2. Add a photo (B), approve it (A)
1. B: **Your photo → Take photo**. Allow the camera. Take it, then **Use this photo**.
   Expect: front camera, the photo the right way up, "Waiting for your class rep".
2. A: **Review (1 waiting)**. Expect B's name, matric number and photo. **Approve**.
3. B: reopen the app. Expect "Approved", with only **Delete my photo**.

## 3. A Test: selfie and review
1. A: start a session as **Test** (sound turns on). Turn the media volume right up.
2. B: **Find my class**, **Listen for sound**, wait for "Bluetooth + sound", **Check in**.
   Expect: the selfie screen with a gesture. Take it, **Use this photo**, then the
   fingerprint prompt, then "Recorded. A person will review this check-in."
3. A: **Review**. Expect B's approved photo next to the selfie, the gesture asked for, and
   **Match / No match / Unsure**. Can you judge the face and the gesture at that size?
   Tap **Match**.

Note how long step 2 takes. If the app says "Lost the signal", note it and tap **Check in**
again (the selfie is kept).

## 3a. The live radar (A)
1. Start a session from the orange button. Expect the dark live screen by itself.
2. B checks in. Within about 3 seconds: a circle with B's first name pops up on the radar, waits
   a moment, flies into the big number, and the number goes up by one as it lands. B then
   appears under "Just arrived".
3. Leave the screen open for a few minutes: is it smooth, and does the phone get warm?
4. With animations off (Android accessibility settings): no circles; the number just changes.

## 3b. Who has not checked in (A)
While the session is live and B has not checked in: on A's live screen, **Who's missing** shows "1 not
checked in yet". Tap **Who's missing**: a list of names and matric numbers opens. Tap **Copy for
WhatsApp**, open any chat and paste: expect a bold course name, the date, "Not checked in yet
(n of m)" and a numbered list, with no email addresses. Tap **Share** and pick WhatsApp. Check B
in: within about 10 seconds the list drops B. Do the same from **Attendance register** → course
→ a class, for a past session.

## 4. No match
Repeat test 3 in a new Test session; on B do the wrong gesture; on A tap **No match**.
Expect: the register (test 7) shows B as "Not accepted".

## 5. Offline selfie
A: start a Test. B: turn on airplane mode, then turn Bluetooth back on. Check in with a
selfie. Expect "Saved on this phone". Turn airplane mode off, wait, reopen. Expect it to be
sent, and to appear in A's review queue with its selfie.

## 6. A new fingerprint re-verifies with a selfie
1. B: add another finger in Android settings. Open the app: "key was wiped" → **Set up
   again**. Expect "This phone is new to your account".
2. A: start a **Lecture**. B: check in. Expect a selfie to be asked.
3. A: **Match**. B: reopen the app. Expect the "new to your account" line gone, and the next
   Lecture check-in asks for no selfie and says "Checked in".

## 7. The register and CSV (A)
**Attendance register** → the course → a session. Expect everyone on the course with
Present / To be reviewed / Not accepted / Absent. **Save this session as CSV**, then **Save
the whole course as CSV** (from the list of sessions). Open both files on the phone (Google
Sheets). Expect names, matric numbers and times to read correctly.

## 7b. The printed register (PDF)
1. **Manage class → Department**: type the department's full name, **Save department**.
2. **Attendance register** → the course → **Save PDF** (choose Downloads), then **Share** (to
   yourself on WhatsApp), then **Print** (choose "Save as PDF" if you have no printer).
   Open each file. Expect the school name, department, class, course and date at the top, a
   table with matric numbers, names and times, "Present x of y", and the signature line.
3. Tick **List absent students**, save again: expect an Absent list.
4. Whole course: **This month**, tick **Add a sheet for every class**, save: expect the
   summary first, then a sheet per class.
5. If you have a printer, print one sheet: are the table and signature line readable, and is
   anything cut off at the edges?
6. A name with Yoruba letters (ẹ, ọ, ṣ): do the dots appear under the letters?

## 8. Phone without a fingerprint sensor (if you can find one)
Set it up, check in to a Lecture. Expect a selfie every time and "A person will review".

## Not covered
A hall full of students checking in at once; whether reps keep up with reviewing; how many
Test students lose the signal while taking a selfie.
