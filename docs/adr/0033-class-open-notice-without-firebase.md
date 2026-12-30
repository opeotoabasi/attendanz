# 0033: "Class is open" notices without Firebase

Date: 2026-12-16. Status: accepted (owner: swipeable, gone after check-in, no Firebase).

## Context
ADR 0022 delivers "EEE101 is open" through Firebase Cloud Messaging, which needs a Firebase
project the owner chose not to make. Without it nothing can wake a closed app.

## Decision
- The notice works in every build. With Firebase (a `google-services.json`) Google delivers it
  to a closed app as before. Without it, `ClassWatcher` asks `GET /sessions/active` once a
  minute while Attendanz's process is alive (also at once when the app is left) and shows the
  notice itself.
- Who gets one: every student of a course with an open session who is not in it. Whoever
  started it is already in (ADR 0023) so they get none; the server's `my_status` says so.
- It has a countdown to the closing time, a Check in button, can be swiped away (not
  ongoing), alerts once, and disappears when the student checks in (or saves a check-in to
  send later), when the class closes, or when they sign out. A rejected check-in leaves it.
- Nothing is shown, and nothing is asked of the server, while the app is open: Today says it.
- Off until the student turns it on (Android's permission asked then). The prompt says plainly
  that a phone that has closed the app in the background may not tell them.
- No new data collected, no location, no new library. About one small request a minute while
  the process lives.

## Consequences
- A phone that was restarted, force-stopped, or had Attendanz frozen by battery saving hears
  nothing until the app is opened. Only Firebase fixes that. The owner knows.
- The server sends no push when a session is extended; the watcher simply sees the new
  closing time on its next look.

## On by default (2026-12-30, owner's choice)
- Without Firebase the notices are **on from the start**: nothing leaves Attendanz's own server,
  and the app already shows the same classes on Today. Android's permission question (Android 13
  and up) is put once, on Today; a refusal stands, and Me shows "Blocked in your phone's settings".
  The switch in Me turns them off, and that choice is kept.
- **With Firebase the student is still asked first** (the question card on Today). Turning them on
  there tells Google about the phone, a new flow of personal data, so it stays an explicit choice
  until the owner decides otherwise and the consent text says so (ADR 0019, 0022).
- Someone who earlier answered "Not now" keeps that answer.

