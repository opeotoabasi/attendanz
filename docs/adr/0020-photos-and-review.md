# 0020: Selfies, enrolment photos and the review queue

Date: 2026-12-08. Status: accepted by the project owner.

**Context:** "right person" so far rests on the phone's fingerprint unlock, which anyone
whose finger was enrolled on that phone can pass. Check-ins marked for review had nobody to
review them.

## Decision

- **People judge faces; no automatic face matching.** The free face-matching models we know
  of have licences that forbid this use or are weaker on darker skin.
- **No liveness software.** The app asks for a gesture (hold up two fingers, thumbs up, open
  palm, touch your ear, touch your nose) and the reviewer is told which. This replaces
  "liveness selfie" in CLAUDE.md.
- **Enrolment photo:** one per student, kept encrypted (this replaces CLAUDE.md's "store a
  face template, not raw photos": a person cannot compare a selfie with a template). Taken
  in the app, approved by the student's class rep or an assistant. No student ID photo.
  Once approved it can only be replaced after the student deletes it.
- **When a check-in needs a selfie:** every Test; a fifth of a Tutorial; every check-in
  from a new phone (or after the phone's fingerprints changed) until one is accepted; every
  check-in from a phone with no fingerprint-protected key (ADR 0010).
- **Which fifth, and which gesture,** come from a hash of the session's short id and the
  student's id (token-spec section 8), not from a server dice roll, so the phone knows both
  with no internet and cannot choose them. A student can learn that they are asked only at
  the moment of checking in; leaving then is the same as not coming.
- **The selfie's hash is signed** with the rest of the check-in, so it cannot be swapped or
  added afterwards. The photo travels in the same request and waits in the same offline
  queue.
- **Review:** the class rep and assistant reps of the course's class; never one's own
  check-in. *Match* accepts, *no match* refuses (the only way a check-in is ever refused
  after it was stored: never by a score), *unsure* hides it from that reviewer so another
  decides. A person's decision can be corrected; a machine acceptance is not reviewed.
  *Match* on a selfie from a new phone makes that phone trusted (closes ADR 0005).
- **Deletion:** a selfie is deleted as soon as someone decides *match* or *no match*, or
  after 7 days. A rejected enrolment photo is deleted at once; the student can delete
  theirs at any time.
- **Storage:** AES-256-GCM in the database with the server's key, bound to the row it
  belongs to. No separate file storage.

## What this does not stop

- A reviewer who does not look carefully, or who covers for a friend.
- A live helper: someone absent sends a picture with the right gesture to a friend holding
  their phone, and a modified app substitutes it for the camera. The room signals still
  have to be right.
- A rep with no assistant has nobody to approve their photo or review their check-ins:
  they stay "to review" in the register.
