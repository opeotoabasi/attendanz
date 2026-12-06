# 0015: A proof for every room signal; tiers; confidence scoring

Date: 2026-12-05. Status: accepted (Phase 3 plan; the score numbers approved by the
user on 2026-12-06).

**Context:** in v2 a check-in carried one token and a list of signals the phone *said* it
used. The server could check the token but not the list, so "heard Bluetooth and sound"
was the phone's word. The Test tier needs two room signals, and the score should rest on
what the server can check. The session's tier was stored but did nothing, and the score
was a Phase 1 placeholder.

## Decision 1: one token per signal (token-spec v3)

- The session secret yields a separate token for Bluetooth (unchanged), sound and QR
  (token-spec section 2).
- A check-in carries one **proof** per signal heard: signal, window, token. The signed
  bytes cover every proof.
- A signal is **proven** when its token is right for its window, the window lies in the
  session, and it is fresh (or the check-in is queued, ADR 0008). Only proven signals
  count. A failed proof raises its flag (`token_mismatch`, `stale_token`, ...), which sends
  the check-in to review, as before.
- GPS stays an optional sanity check and never counts as a room signal. Phase 3 does not
  score it (there are no venue coordinates yet).

## Decision 2: tiers

The rep picks the tier when starting a session; it cannot change during the session.

| Tier | Room signals needed | Phase 3 | Later |
|---|---|---|---|
| Lecture (default) | any one proven: Bluetooth, sound or QR | as described | — |
| Tutorial | as Lecture | behaves like Lecture | Phase 4 adds a liveness selfie for a random sample |
| Test | Bluetooth **and** sound, both proven | sound is always on for a Test session | Phase 4 adds a reviewed liveness selfie for everyone |

A Test check-in without both gets `missing_required_signal` and goes to review. A QR proof
never counts towards a Test's two signals.

## Decision 3: the score

```
evidence = 100  if Bluetooth or sound is proven
           60   if only QR is proven
           0    if nothing is proven (also flagged no_room_signal)
score    = evidence − 20 if queued offline − 20 if relayed (when relay exists) − 40 per flag
           clamped to 0..100
accepted   if there are no flags and score ≥ 70; otherwise pending_review
```

| Check-in | Score | Result |
|---|---|---|
| Bluetooth or sound, online | 100 | accepted |
| Bluetooth or sound, sent later from the offline queue | 80 | accepted (unchanged) |
| QR only, online | 60 | review |
| QR only, offline | 40 | review |
| Any flag | lower | review |

**Why QR alone goes to review:** a photo of the code can be forwarded to someone outside
the room within the 45 seconds a token is accepted. QR is the last resort for when
Bluetooth and sound fail, so a person checks those check-ins. Until Phase 4's review
screens exist they wait as `pending_review`, and the student sees "A person will review
this check-in". (Rejected: 70, which would accept them online.)

The flags and proven signals stored with each check-in are the reasons behind its score,
so a reviewer can see why it is there. Never a hard reject on a score (CLAUDE.md).

## Consequences

- Payload v3 replaces v2 before the pilot; there are no v2 phones in use to support.
- New flag `missing_required_signal`.
- The student app learns a session's tier from `GET /sessions/active`, so it knows to
  listen for sound; offline, it listens for both when Bluetooth alone is not heard.
