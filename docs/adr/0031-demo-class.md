# 0031: A demo class for people with no school email

Date: 2026-12-14. Status: accepted (owner).

## Context
Competition judges and other visitors have no OAU email, so they cannot sign in, and signing
up for a real class needs its rep's approval.

## Decision
- "Try the demo class": name and any email that is not a school one, a code, a short consent.
  A private class is made at once (department code `DEMO`, which no email or matric number can
  produce) with one course, a lecture today, ten made-up classmates and three past meetings.
- A switch: **Student** or **Class rep** (one rep per class). Students get nine free days so
  the payment screens show; reps are free, as everywhere.
- While a demo rep's session runs, eight classmates check in three seconds apart; two never
  do, so there is someone to mark by hand.
- The rep can hold places for up to five more people by email; they sign up the same way and
  land in that class. No email is sent to them.
- No photos or selfies in the demo, so Test and Tutorial sessions are refused and a new phone
  is trusted without one.
- Walls: demo people cannot be added to a real class, a demo class has no assistants and no
  add-by-email, and demo accounts cannot claim or start a real class.
- Everything is deleted seven days after the class was made (when the next demo starts, or by
  `python -m attendanz.retention`). At most 30 classes an hour. `demo_enabled` turns it off.
