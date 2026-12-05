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
| GET | `/auth/me` | signed in | Own profile (matric number derived from email) |
| PATCH | `/auth/me` | signed in | Change own display name (`{"name": ...}`, 1–100 characters). First suggested from the email |
| POST | `/devices/challenge` | student | A 10-minute key attestation challenge |
| POST | `/devices` | student | Bind a phone's public key with its attestation chain. First is `active`, later ones `pending_reverification`. Returns the device's trust flags |
| GET | `/devices/current` | student | The student's bound phone (404 if none) |
| POST | `/courses` | signed in | Create a course. Student → unconfirmed class rep; staff → lecturer |
| GET | `/courses` | signed in | My courses and my role in each |
| GET | `/courses/{id}/members` | lecturer, class rep | Members and roles |
| POST | `/courses/{id}/enrolments` | lecturer, class rep | Enrol students by school email |
| POST | `/courses/{id}/lecturer-invites` | lecturer, class rep | Invite a lecturer by staff email |
| GET | `/invites` | signed in | My pending lecturer invites |
| POST | `/courses/{id}/accept-invite` | invited staff | Become the course's lecturer |
| POST | `/courses/{id}/class-reps` | lecturer | Appoint or confirm a class rep |
| DELETE | `/courses/{id}/class-reps/{user_id}` | lecturer | Remove a class rep (stays enrolled) |
| POST | `/sessions` | lecturer, class rep | Start a session: returns id, short id, **secret**, server time |
| GET | `/sessions/{id}/broadcast` | lecturer, class rep | Re-fetch the secret while the session is live |
| POST | `/sessions/{id}/end` | lecturer, class rep | End a session |
| GET | `/sessions/active` | student | Live sessions for my courses (no secret) |
| GET | `/sessions/running` | lecturer, class rep | Live sessions of courses I run (no secret), to resume or end them from any phone |
| GET | `/sessions/{id}/checkins` | lecturer, class rep | Attendance for a session |
| POST | `/checkins` | student | 1–50 signed check-ins, each naming its session by short id; each result gives the matched `session_id`. See `token-spec.md` |

Admins pass every lecturer/class-rep check. There is no admin API yet; the admin role is
set directly in the database.
