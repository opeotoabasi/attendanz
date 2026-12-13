# 0013: Classes, rep codes and assistant reps

Date: 2026-12-05. Status: accepted. Replaces most of ADR 0003. Staff sign-in is off, so
lecturers no longer invite or confirm reps.

**Structure:** class → courses → lectures (sessions). A **class** is one department and
entry year, for example EEG 2025. It is read from the school email
(`…eeg2025045@student.oauife.edu.ng`).

**Membership is automatic.** Every student whose email gives EEG + 2025 is a member of
that class, whether they signed up before or after the class was set up. Nobody types
enrolment lists. A course's students are the class members, minus the members the rep
removed from it (electives), plus students from other classes the rep added by email
(carry-overs).

**Who is the rep: one-time codes.** The project admin runs
`backend/scripts/rep_codes.py issue EEG/2025 …`, keeps the printed codes privately (never
in git), and gives each rep their code. A student enters it in the app.
- **Only for its class:** the code works only for a student whose email matches its
  department and year.
- **Single use, short life:** it works once and expires after 30 days. A newer code for
  the same class cancels an unused older one.
- **Hard to guess:** it has 40 random bits, it is stored only as an HMAC, and a person
  gets 5 wrong tries per hour.
- **Handover:** a new code makes its user the rep. The previous rep becomes an ordinary
  member, and the assistants stay.

**Assistant reps:** the rep appoints classmates as assistants and can remove them.
Assistants can do everything the rep can (courses, timetable, sessions, attendance),
except appoint or remove assistants.

**Safeguards kept from ADR 0003:**
- Students who are neither rep nor assistant can never run a session.
- The rep's and the assistants' own check-ins always go to review (flag
  `class_rep_self_checkin`).
- In Phase 4, nobody reviews their own check-in.
- Changed by 0023: whoever starts a session is marked present without checking in.

**Gone:** lecturer invites, lecturer confirmation and "unconfirmed" sessions. A code
proves who the rep is up front. Lecturers may return later, for example with read-only
attendance.

**Risks:**
- A rep who shares the code, or loses it to a classmate before using it, hands over the
  class. The admin issues a new code to fix that.
- The admin's code list is sensitive and must be kept private.
