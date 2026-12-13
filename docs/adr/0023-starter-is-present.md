# 0023: Whoever starts a class is present

Date: 2026-12-12. Status: accepted by the project owner.

**Context:** the session is broadcast by the starter's own phone, so that phone cannot check in
by hearing itself. Under ADR 0003 and 0013 a rep's own check-in always went to review.

## Decision

- Starting a session (now, from a download with no internet, or reported after it ended) records
  the starter as present: accepted, score 100, flag `started_the_session`, no device and no
  signals. Shown as "Started the class".
- Only if they take the course. A later report of the same start adds nothing.
- Everyone else, including the other reps and assistants, checks in as before. A rep's own
  check-in in a session someone else started still goes to review, and nobody reviews their own.
- `checkins.device_id` may be empty (migration `e7b2c9d40f18`).

## Trade-off

The starter is trusted: nothing proves they stayed in the room. No new personal data.

Sessions that ran before this change are not altered.
