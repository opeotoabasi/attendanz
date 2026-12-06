# 0018: Starting a planned lecture with no internet

Date: 2026-12-05. Status: accepted (Phase 3 plan).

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

## Risks (threat model)

- Secrets sit on reps' phones up to 24 hours ahead. Someone with a rep's unlocked,
  compromised phone could work out tokens for that lecture. That is no worse than a rep
  sharing a live session's tokens, which a rep can already do, and every check-in still
  needs a student's own bound phone and fingerprint.
- A rep's phone clock may drift after its last sync. Students' phones recover the window
  from the advert, so a few seconds' drift only marks tokens stale; a drift of over 15
  seconds sends check-ins to review rather than losing them.
