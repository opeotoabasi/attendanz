# 0025: Marking attendance by hand

Date: 2026-12-13. Status: accepted by the project owner.

**Context:** some students are in class but cannot check in (no phone, dead phone, app
problem).

## Decision

- The class rep and assistant reps can mark a student of the course present, for a class that
  has started: an absent student, or one whose check-in was refused. Never themselves. A
  check-in waiting for review is decided in review instead.
- A reason is required (no phone, phone dead, app problem, or other with a note of up to 100
  characters). Who marked, and why, stays on the record: the rep and assistants see it in the
  register and CSV, and the student sees it in History.
- It counts as present everywhere, and can be undone by any of them.
- Flag `marked_by_hand`; no phone, no signals.

## Trade-off

This trusts the rep completely. The record says who did it, so it can be questioned.

A note may say something personal (for example illness); it is listed in the data inventory.
