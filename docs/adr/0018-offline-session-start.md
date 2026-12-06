# 0018: Starting a planned lecture with no internet

Date: 2026-12-05. Status: accepted (Phase 3 plan); built 2026-12-06 (see "As built").

**Context:** the offline roadmap (2026-12-05) puts this in Phase 3. Today a session's
secret comes from the server when it starts, so the rep's phone needs the internet at that
moment. Students can already check in offline (ADR 0008).

## Decision

- **Prepared sessions.** For every planned lecture of a class that starts within the
  next **24 hours** and is not cancelled, the server creates the session ahead of time,
  marked *prepared* (not started), with its secret and short id. `GET /sessions/prepared`
  gives them to the class rep and assistant reps.
- **On the phone.** The app downloads them when it opens, when a rep page is shown, and
  in a daily background job when online. It stores them in its database with the secret
  encrypted by a Keystore key (no fingerprint needed for this key), and deletes each one
  after its lecture ends or when the server stops listing it.
- **Starting.** Online, starting a lecture uses its prepared session if there is one, so
  every phone of the class broadcasts the same session. Offline, the app starts from the
  stored details, within the same times as online (15 minutes before the lecture until its
  end), using the clock offset from its last server response. It records the start (and
  end) and reports them when back online.
- **On the server.** A prepared session accepts check-ins whose windows lie between 15
  minutes before the lecture and its end, whether or not its start was reported. Its
  `started_at` is the reported start, else the earliest check-in. It ends at the reported
  end, else at the lecture's end.
- **Only planned lectures.** An unscheduled session still needs the internet to start.

## Changes after download

- Lecture cancelled or moved: the server deletes or moves its prepared session; phones
  catch up on their next download. A phone that starts a cancelled lecture's stale
  session offline still collects check-ins; they are flagged `lecture_cancelled` and go to
  review.
- **An assistant is removed:** the server gives the class's prepared, unstarted sessions
  new secrets, so the removed person's copies are useless. The other phones download the
  new ones.

## As built on the server (2026-12-06)

- A prepared session is a normal session row with `prepared` set. Until someone starts it,
  `started_at` is the earliest start the lecture allows (15 minutes before) and `expires_at`
  is the lecture's end. It is made on the first `GET /sessions/prepared` by a rep or
  assistant of the class (no background job), and lists on students' `/sessions/active`
  inside that window, so a student's app knows to accept its adverts.
- **Starting online** converts the lecture's prepared session (same id, secret and short id
  on every phone); `started_at` stays the early bound so tokens a phone already issued
  offline stay inside the session.
- **Reporting** (`POST /sessions/{id}/report`) marks it started, sets how long it lasts as
  for an online start, and records the end. `started_at` is not moved.
- **Dropping is retiring**: `ended_at` is set to now and nothing is deleted. It happens when
  the timetable changes, a lecture is cancelled, or an assistant is removed. A phone that
  started it offline still finds its session; windows after the retirement fall outside the
  session and go to review (`window_outside_session`), and check-ins for a cancelled lecture
  also get `lecture_cancelled`. Never a lost check-in, never a hard reject.
- **Tier**: an offline start is always Lecture. Choosing Test needs the internet to start,
  because a Test's rules must be known to the server before the first check-in arrives.

## As built on the phone (2026-12-06)

- Downloaded on opening the rep's screens and by a background job twice a day while online
  (the job is scheduled once a person is known to run a class). Stored in the app's database
  with the secret encrypted by a Keystore key (no fingerprint), and removed at sign-out.
- With no internet, the rep's screen lists the downloaded lectures with **Start (no
  internet)** inside the same time rule as the server (15 minutes before until the end;
  `LectureWindow` in `:core`). Pressing a lecture's normal Start with no internet falls back to
  the same thing.
- The broadcast service runs a session this phone started offline from the stored details
  (same 15 s tokens; it stops 4 hours after the start, as an online one). Starting and ending
  are remembered and sent to the server by a background job as soon as there is a network.
- A report the server refuses (409, the session was replaced) drops the stored copy.

## Risks (threat model)

- Secrets sit on reps' phones up to 24 hours ahead. Someone with a rep's unlocked,
  compromised phone could work out tokens for that lecture. That is no worse than a rep
  sharing a live session's tokens, which a rep can already do, and every check-in still
  needs a student's own bound phone and fingerprint.
- A rep's phone clock may drift after its last sync. Students' phones recover the window
  from the advert, so a few seconds' drift only marks tokens stale; a drift of over 15
  seconds sends check-ins to review rather than losing them.
