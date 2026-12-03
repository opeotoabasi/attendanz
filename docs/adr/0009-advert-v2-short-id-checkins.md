# 0009: Advert carries the window; check-ins name the session by short id

Date: 2026-12-03. Status: accepted. Replaces spec v1 (never used by a phone).

**Problems with v1:**

1. The advert did not say which 15-second window its token belonged to, so the student's
   phone guessed from its own clock. A phone clock more than about 15 s off would send
   honest students to review.
2. A check-in named the session by its UUID, which a student's phone only learns from the
   server. A student who was offline when the session started could not check in at all,
   which defeats the offline queue.

**Decision (spec v2):**

- The advert adds the window's low 16 bits (17-byte payload, Manufacturer Specific Data,
  test company id `0xFFFF` until a real one is registered). The phone rebuilds the full
  window from them and its own clock, which works for clocks up to ~5.6 days off.
- The check-in carries the advert's `short_id` instead of the session UUID, and it is
  signed. The server finds the session from the short id, the window, and the student's
  own courses, and returns the matched `session_id`.
- `client_timestamp` is the phone's best estimate of server time (its clock corrected by
  the offset from its last server response), so offline check-ins from a phone with a
  wrong clock are not flagged for `client_time_mismatch` unless the clock was changed
  after the last sync.

**Consequences:** short ids only need to be unique among live sessions, as before; two of
a student's own sessions sharing a short id are told apart by the window. The token still
binds the full session UUID through the HMAC, so knowing a short id gives nothing.
