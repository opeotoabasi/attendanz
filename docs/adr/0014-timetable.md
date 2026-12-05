# 0014: A timetable planned in advance

Date: 2026-12-05. Status: accepted.

**Decision:** the rep (or an assistant) sets the class's **semester dates** and, for each
course, **weekly slots**: a day, start and end time, and venue (optional). The server
turns these into stored **lectures**, one per slot per week between the semester dates.
Times are Nigerian time (WAT, UTC+1, no daylight saving). Weekdays are ISO: 1 Monday to
7 Sunday.

**Changes:**
- Editing a slot, or the semester dates, updates **future** lectures only. They take the
  new time and venue, and stay cancelled if they were cancelled.
- Past lectures, and any lecture that already had a session, are never changed or
  deleted.
- The rep can **cancel** a lecture (and undo it), unless attendance was already taken.
- The rep can **add an extra lecture** on any day from today, for example a make-up
  class.

**Starting a session:** the rep picks today's lecture. It can start from 15 minutes
before the lecture until the lecture's end; a cancelled lecture cannot start. An
**unscheduled session** (no lecture) can start at any time. It is marked by having no
`lecture_id`.

**Why stored rows instead of computing dates on the fly:**
- Cancellations, extras and the session link need a row to hang on.
- "Today's lectures" is a plain query.
- Later uses: Phase 3's offline start can download the details of upcoming lectures, and
  Phase 5's reports can count missed lectures.

**Not personal data:** times and venues.
