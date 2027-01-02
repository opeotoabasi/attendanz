# 0037: Classes taken before Attendanz, and ordering by name

Date: 2027-01-02. Status: accepted (owner asked for both).

## Context
A class in the middle of the semester starts using Attendanz after several lectures have
already been taken on paper. The register, its CSV and the printed sheet would show those
students absent from every earlier class. Separately, reps asked to see the register by name as
well as by matric number.

## Decision
Ordering:
- Every register, CSV and PDF endpoint takes `order=matric|name`. Matric stays the default, so an
  installed app that does not send it behaves as before.
- By name means the display name as typed, ignoring accents and capitals ("Ọlámidé" sits among
  the O's). Students with no name come last, in matric order. It is not a surname sort: the
  name is free text, and there is no reliable surname.
- The app has one choice, Matric number or Name, that applies to the list on screen and to
  everything saved, shared or printed from it.

Past classes:
- A rep or assistant adds a past class for a course: the date and start time, the length (15 to
  240 minutes, default 60) and the students who were there. The server creates a session that
  is born over (`on_paper = true`, `ended_at = expires_at`), so nobody can check in to it, and
  marks each listed student present by hand (ADR 0025) with the reason `before_attendanz`,
  "Taken before Attendanz".
- The students see it in History as "Recorded by your class rep" with that label. The register,
  CSV and printed sheets count it like any other class.
- Limits: the class must already be over; its date must sit inside the class's semester dates,
  or within the last 180 days when it has none; it may not overlap another class of the course;
  at most 500 students. Everyone listed must take the course.
- Nobody marks themselves, as in ADR 0025: the rep cannot list themselves, and another rep or
  assistant can mark them afterwards. The reason `before_attendanz` cannot be used on an
  ordinary mark.
- A past class can be removed again (`DELETE /courses/{id}/past-classes/{session_id}`), which
  removes its marks. An ordinary class cannot be removed this way.
- Asking the rep to paste matric numbers is done in the app, which matches them against the
  course's student list (full "EEG/2025/047", or a short "047"/"47"/"3" inside one class) and
  shows any it could not match. The server only receives student ids.

## Consequences
- New column `sessions.on_paper` (migration `f2c8a6b1d394`). No new personal data: the marks
  hold the same fields as any hand-marking (who, when, reason).
- An older app shows the new reason as its raw text ("before_attendanz") in History until it is
  updated; it does not fail to read it.
- A wrong date on a past class is fixed by removing it and adding it again.
