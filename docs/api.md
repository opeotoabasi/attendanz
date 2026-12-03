# API (planned)

REST/JSON over TLS. **Status: outline.** Request and response shapes are defined in
Phase 1; FastAPI also serves the generated schema at `/openapi.json` outside production.

| Method | Path | Who | Phase | Purpose |
|---|---|---|---|---|
| GET | `/health` | anyone | 0 | Liveness check |
| POST | `/auth/request-code` | anyone | 1 | Send a one-time code to a school email |
| POST | `/auth/verify-code` | anyone | 1 | Exchange the code for an access token and refresh token |
| POST | `/auth/refresh` | signed in | 1 | Rotate the refresh token |
| POST | `/devices` | student | 1 | Bind a device public key (one active per student) |
| POST | `/courses` | class rep, lecturer | 1 | Create a course |
| POST | `/courses/{id}/invite-lecturer` | class rep | 1 | Invite the lecturer by staff email |
| POST | `/courses/{id}/confirm-rep` | lecturer | 1 | Lecturer confirms the class rep |
| POST | `/courses/{id}/enrolments` | class rep, lecturer, admin | 1 | Add students (list or CSV) |
| POST | `/sessions` | lecturer, class rep | 1 | Start a session; returns id, short id, secret, server time |
| POST | `/sessions/{id}/end` | lecturer, class rep | 1 | End a session |
| GET | `/sessions/active` | student | 1 | Live sessions for the student's courses |
| POST | `/checkins` | student | 1 | Submit one check-in or an offline batch |
| GET | `/sessions/{id}/checkins` | lecturer, class rep | 1 | Session attendance |
