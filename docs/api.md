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
| POST | `/classes/claim` | student | Enter a rep code (`{"code": ...}`): become rep of your class, creating it on first use (ADR 0013) |
| GET | `/classes/mine` | student | My class (by email) and my role: rep, assistant or member. 404 until its rep sets it up |
| PATCH | `/classes/{id}` | rep, assistant | Rename the class |
| GET | `/classes/{id}/members` | rep, assistant | Everyone in the class, with roles |
| POST | `/classes/{id}/assistants` | rep | Appoint a classmate as assistant rep, by email |
| DELETE | `/classes/{id}/assistants/{user_id}` | rep | Remove an assistant |
| POST | `/classes/{id}/courses` | rep, assistant | Create a course in the class (code unique in the class) |
| GET | `/courses` | signed in | Courses I take, and courses I run (`runs`, `takes`) |
| PATCH | `/courses/{id}` | rep, assistant | Change code or title |
| GET | `/courses/{id}/students` | rep, assistant | Who takes it: class members (`class`) and carry-overs (`extra`) |
| POST | `/courses/{id}/students` | rep, assistant | Add carry-overs by email, or take back removed class members |
| DELETE | `/courses/{id}/students/{user_id}` | rep, assistant | Remove a carry-over, or mark a class member as not taking it (elective) |
| POST | `/sessions` | rep, assistant | Start a session: returns id, short id, **secret**, server time |
| GET | `/sessions/{id}/broadcast` | rep, assistant | Re-fetch the secret while the session is live |
| POST | `/sessions/{id}/end` | rep, assistant | End a session |
| GET | `/sessions/active` | student | Live sessions for courses I take (no secret) |
| GET | `/sessions/running` | rep, assistant | Live sessions of courses I run (no secret), to resume or end them from any phone |
| GET | `/sessions/{id}/checkins` | rep, assistant | Attendance for a session |
| POST | `/checkins` | student | 1–50 signed check-ins, each naming its session by short id; each result gives the matched `session_id`. See `token-spec.md` |

Admins pass every rep/assistant check. There is no admin API: rep codes come from
`backend/scripts/rep_codes.py`, and the admin role is set directly in the database.
