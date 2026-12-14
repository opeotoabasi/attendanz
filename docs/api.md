# API

REST/JSON over TLS. Outside production, FastAPI serves the full request and response
schemas at `/docs` and `/openapi.json`; that is the reference. This page is the map.

All routes except `/health` and `/auth/*` need `Authorization: Bearer <access_token>`.

| Method | Path | Who | Purpose |
|---|---|---|---|
| GET | `/health` | anyone | Liveness check |
| POST | `/auth/request-code` | anyone | Email a 6-digit code to a school address |
| POST | `/auth/verify-code` | anyone | Code → access + refresh tokens. First sign-in needs `consent: true` (else 428) |
| POST | `/auth/refresh` | anyone with a refresh token | Rotate the refresh token. Reusing an old one signs the user out everywhere |
| POST | `/auth/consent` | any signed-in user | Agree again after the consent text changed (`{"accept": true, "policy_version": "..."}`); `GET /auth/me` says whether the recorded consent is current (`consent_current`) |
| GET | `/auth/me` | signed in | Own profile (matric number derived from email) |
| PATCH | `/auth/me` | signed in | Change own display name (`{"name": ...}`, 1–100 characters). First suggested from the email |
| POST | `/devices/challenge` | student | A 10-minute key attestation challenge |
| POST | `/devices` | student | Bind a phone's public key with its attestation chain. First is `active`, later ones `pending_reverification`. Returns the device's trust flags |
| POST | `/devices/open-key` | student | Add the phone's no-fingerprint key for Open classes, signed with its check-in key (ADR 0024) |
| GET | `/devices/current` | student | The student's bound phone (404 if none) |
| POST | `/classes/claim` | student | Enter a rep code (`{"code": ...}`): become rep of your class, creating it on first use (ADR 0013) |
| GET | `/classes/mine` | student | My class (by email) and my role: rep, assistant or member. 404 until its rep sets it up |
| PATCH | `/classes/{id}` | rep, assistant | Rename the class; set `department_name` (printed on PDFs; blank clears it); set `semester_start` and `semester_end` together (lectures are planned between them) |
| GET | `/classes/{id}/members` | rep, assistant | Everyone in the class, with roles |
| POST | `/classes/{id}/assistants` | rep | Appoint a classmate as assistant rep, by email |
| DELETE | `/classes/{id}/assistants/{user_id}` | rep | Remove an assistant |
| POST | `/classes/{id}/courses` | rep, assistant | Create a course in the class (code unique in the class) |
| GET | `/courses` | signed in | Courses I take, and courses I run (`runs`, `takes`) |
| PATCH | `/courses/{id}` | rep, assistant | Change code or title |
| GET | `/courses/{id}/students` | rep, assistant | Who takes it: class members (`class`) and carry-overs (`extra`) |
| POST | `/courses/{id}/students` | rep, assistant | Add carry-overs by email, or take back removed class members |
| DELETE | `/courses/{id}/students/{user_id}` | rep, assistant | Remove a carry-over, or mark a class member as not taking it (elective) |
| GET | `/courses/{id}/slots` | rep, assistant | Weekly slots: `weekday` (1 Monday … 7 Sunday), `start`, `end`, `venue`. WAT (ADR 0014) |
| POST | `/courses/{id}/slots` | rep, assistant | Add a weekly slot; future lectures are planned from it |
| PATCH | `/slots/{id}` | rep, assistant | Change a slot; future lectures move and keep their cancellations |
| DELETE | `/slots/{id}` | rep, assistant | Delete a slot and its future lectures (not those with attendance) |
| POST | `/courses/{id}/lectures` | rep, assistant | Add an extra lecture (`date`, `start`, `end`, `venue`) |
| POST | `/lectures/{id}/cancel` | rep, assistant | Cancel a lecture (refused once attendance was taken) |
| POST | `/lectures/{id}/restore` | rep, assistant | Undo a cancellation |
| GET | `/lectures?start=YYYY-MM-DD&days=7` | signed in | Lectures of courses I take or run (default: today, 7 days, at most 31), with `live` and `session_id` |
| POST | `/sessions` | rep, assistant | Start a session, for a lecture (`lecture_id`, from 15 min before its start until its end) or unscheduled (no `lecture_id`), open for `minutes` (1 to 240; none means 4 hours; ADR 0022): returns id, short id, **secret**, server time |
| GET | `/sessions/{id}/broadcast` | rep, assistant | Re-fetch the secret while the session is live |
| POST | `/sessions/{id}/end` | rep, assistant | End a session |
| POST | `/sessions/{id}/extend` | rep, assistant | Keep a live session open longer (`minutes`, 1 to 60), at most 4 hours from now; 409 once it is over |
| PUT | `/me/push-token` | student | Notify this phone when a class opens (`token`: its Firebase installation id; ADR 0022) |
| DELETE | `/me/push-token` | student | Stop notifying me |
| POST | `/sessions/{id}/marks` | rep, assistant | Mark a student present by hand with a reason (ADR 0025) |
| DELETE | `/sessions/{id}/marks/{user_id}` | rep, assistant | Undo that |
| GET | `/sessions/active` | student | Open sessions for courses I take (no secret): live ones, and prepared ones inside their lecture window (ADR 0018). `my_status` and `my_checkin_at` say whether I am already counted |
| POST | `/classes/start` | student | Declare yourself rep of your class, if it has none (ADR 0028) |
| GET | `/join/{dept-year}` | none | The invite page of a class |
| GET | `/me/plan` | student | Free, free months left, paid until, or over; plans and receipts (ADR 0030) |
| POST | `/payments` | student | Start paying for a plan: `method` page (Novac's page), transfer (account number) or ussd (code to dial) |
| GET | `/payments/ussd-banks` | student | Banks that can pay by USSD |
| GET | `/payments/logo.png` | none | Our logo on Novac's page |
| GET | `/payments/{reference}` | student | How one of my payments ended (asks Novac) |
| POST | `/payments/{reference}/check` | student | "I have paid": ask Novac now |
| GET | `/payments/return` | none | Where Novac sends the student back; asks Novac, then offers to open the app |
| POST | `/payments/webhook` | Novac's address | Novac's notice; only makes us ask Novac |
| POST | `/demo/request-code`, `/demo/start` | none | Try the app with no school email: a private demo class (ADR 0031) |
| POST | `/demo/role`, `/demo/invite` | demo | Switch between student and rep; add a second person |
| GET | `/download`, `/download/attendanz.apk` | none | Get the app without an app store |
| GET | `/code` | none | Behind the sign-in email's button: copy the code or open the app (ADR 0029) |
| POST | `/auth/join` | none | Sign up with no school email: code, name, matric number, photo (ADR 0027) |
| GET | `/classes/{id}/join-requests` | rep, assistant | Who is waiting to join |
| POST | `/classes/{id}/join-requests/{user_id}` | rep, assistant | Approve or refuse |
| GET | `/sessions/prepared` | rep, assistant | Sessions made ahead for the lectures of my classes in the next 24 hours, **with secrets** and how long a session lasts, so this phone can start one with no internet. Made on first request; the same on every phone. Retired and replaced when the timetable changes, a lecture is cancelled or an assistant is removed (ADR 0018) |
| POST | `/sessions/{id}/report` | rep, assistant | A phone that started a prepared session offline says so: `started_at`, optional `ended_at`. 409 if the session was replaced meanwhile |
| GET | `/sessions/running` | rep, assistant | Live sessions of courses I run (no secret), to resume or end them from any phone |
| GET | `/sessions/{id}/checkins` | rep, assistant | The check-ins of a session |
| GET | `/courses/{id}/sessions` | rep, assistant | Sessions held for the course, newest first, with counts |
| GET | `/sessions/{id}/register` | rep, assistant | Everyone on the course: `present`, `to_review`, `not_accepted` or `absent` |
| GET | `/sessions/{id}/arrivals?after=` | rep, assistant | Totals and the newest check-ins (at most 50) since a moment, for the live screen; names and matric numbers, no emails |
| GET | `/me/attendance` | student | My own classes held and attended, per course, this semester |
| GET | `/sessions/{id}/register.csv` | rep, assistant | The same as a CSV file |
| GET | `/courses/{id}/register.csv` | rep, assistant | One row a student, one column a session, and totals |
| GET | `/sessions/{id}/register.pdf` | rep, assistant | The printed sheet for one class (ADR 0021). `absent=true` lists absent students |
| GET | `/courses/{id}/register.pdf` | rep, assistant | The course summary as PDF. `start=YYYY-MM-DD` and `end=` cut by Nigerian date; `detail=true` adds every class sheet; `absent=true` |
| GET | `/courses/{id}/sheet.pdf` | rep, assistant | One-sheet register: a tick per student per class (ADR 0026) |
| GET | `/reviews` | rep, assistant | Check-ins waiting for me, oldest first (not my own, nor those I marked unsure) |
| GET | `/reviews/{checkin_id}/selfie` | rep, assistant | The selfie, if still kept |
| POST | `/reviews/{checkin_id}` | rep, assistant | `{"verdict": "match" \| "no_match" \| "unsure"}` (ADR 0020) |
| GET | `/me/photo` | student | My enrolment photo's state: `none`, `pending`, `approved`, `rejected` |
| PUT | `/me/photo` | student | Send an enrolment photo (`{"photo": base64 JPEG}`); needs current consent; 409 once approved |
| DELETE | `/me/photo` | student | Delete my enrolment photo |
| GET | `/photos/pending` | rep, assistant | Enrolment photos waiting in my class |
| GET | `/photos/{user_id}` | the student, their reviewers | The enrolment photo |
| POST | `/photos/{user_id}` | rep, assistant of the student's class | `{"approve": true \| false}`; never one's own |
| POST | `/checkins` | student | 1–50 signed check-ins (payload v3: one proof per room signal heard), each naming its session by short id; each result gives the matched `session_id`. See `token-spec.md` section 6 and ADR 0015 |

Admins pass every rep/assistant check. There is no admin API: rep codes come from
`backend/scripts/rep_codes.py`, and the admin role is set directly in the database.
