# 0022: Timed sessions, and telling the class when one opens

Date: 2026-12-12. Status: both asked for by the project owner. Notices are off until a Firebase
project is set up.

## Timed sessions

- The rep sets how long students can check in: a dial from 1 to 60 minutes, **5 by default**,
  with 5, 10, 15 and 30 as shortcuts. The API takes up to 240 minutes; a client that sends none
  gets the old limit (4 hours).
- It closes by itself: the server by its own clock, the broadcasting phone by server time, with
  a countdown on the rep's live screen and on the students' Today. "+5 min" extends it (at most
  4 hours from now).
- A check-in made after it closed is **recorded for review** (`window_outside_session`), not
  refused (ADR 0004).
- A session started with no internet is timed by the phone, and "+5 min" works there too. The
  phone then reports the end. Until it does, the server only knows its own 4-hour limit, so
  check-ins are judged by that.

## Notices

**Context:** a short session is easily missed. Android stops apps that wait in the background,
so a message that arrives at once has to come through Google's push service.

- **Firebase Cloud Messaging** (free), HTTP v1. The server signs in with a service account key
  kept outside the repo, using the PyJWT it already has. The app uses `firebase-messaging`
  26.0.3 without analytics, and addresses phones by Firebase installation id, as Google now asks
  (registration tokens are deprecated).
- **Opt-in.** Today asks once, in plain words, and Me has a switch. Until a student says yes
  nothing about them goes to Google. Turning it off, or signing out, removes the address from
  our server and deletes the installation id at Google.
- **The message holds** the course code and title, the session's id and its closing time. Never a
  name, matric number, token or secret. It is sent to everyone who takes the course and said
  yes, except the person who started the session, and is not delivered after the session closes.
- **On the phone:** "EEE101 is open", counting down, with a **Check in** button that opens the
  check-in page already listening. The fingerprint is still needed, and the notice proves nothing
  about the room: a student who is not there is told too, and still cannot check in.
- One phone a student. Starting a session never waits for Google and never fails because of it.
- **Without a Firebase project** (no `google-services.json` in the build, no
  `ATTENDANZ_FCM_CREDENTIALS_FILE` on the server) everything works and notices are hidden.

## Limits

- Phones without Google Play services get none.
- A session started with no internet notifies nobody.
- Some phone makers (Tecno, Infinix, Xiaomi) hold back notices for apps that battery saving has
  stopped. This has to be tried on real phones.

## Setting it up

1. console.firebase.google.com → Add project. Analytics is not needed.
2. Add an Android app with the package name `dev.attendanz.app.debug` (test builds) and, later,
   the final one. Download `google-services.json` into `android/app/` (git ignores it) and
   rebuild the app.
3. Project settings → Service accounts → Generate new private key. Keep the file outside the
   repo, and put its path in `ATTENDANZ_FCM_CREDENTIALS_FILE`. Restart the server.
