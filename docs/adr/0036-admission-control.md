# 0036: Letting requests in a few at a time

Date: 2026-12-30. Status: accepted (owner asked for the fix after the burst test).

## Context
Before the class pilot the owner asked for a stress test of a whole class checking in at once.
`backend/tests/load/loadtest.py` signs in a rep and N made-up students and fires every check-in
together, on a throw-away schema of the local test database, with the server limited to 10% of
one CPU (Render's free size) by `systemd-run`.

With 100 students in the same second, 130 requests out of 300 failed with
`QueuePool limit of size 5 overflow 10 reached, connection timed out, timeout 30.00`, the rest
waited 10 to 60 s, and 300 students all but stopped the server. Removing the CPU limit did not
help, so the cause is not the CPU.

A request takes a database connection at its first query (the sign-in check) and keeps it until
the request ends, but it crosses several worker threads: the dependencies, the endpoint, and
closing the session. Under a burst every worker thread is busy with a request waiting for a
connection, while the requests that hold the connections wait for a worker. Neither side can
move until the pool gives up after 30 s. A bigger pool (45) helped in one run and not in the
first burst of another, and giving the closing its own threads did not help, because the wait
also happens between the sign-in check and the endpoint. Only limiting how many requests are
inside at once removes the circle.

## Decision
- A small pure-ASGI middleware (`attendanz/limits.py`, `ConcurrencyLimit`) lets at most
  `ATTENDANZ_MAX_CONCURRENT_REQUESTS` (default 10) requests be worked on at once. The others wait
  in the event loop, which costs no thread and no connection.
- 10 is below the pool (15), so an admitted request always finds a connection, and a few are
  left for the background jobs (notices, saving the request timings).
- `/health` is never made to wait (the keep-awake ping uses no database).
- The middleware sits inside the timing middleware, so waiting in line counts as response time
  in the Stats screen.
- 0 turns it off.

## Result (local; 100 students at the same second, three rounds each)
- **Server at full speed (no CPU limit):** before, 40 to 60 requests a round failed after 30 s.
  Now all 100 check-ins are accepted in under 3 s (median 1.3 s).
- **Server at 10% of a CPU:** before, 130 requests failed in three rounds. Now none fail, but the
  burst takes about 34 s to drain, a check-in waits a median of 16 s, and because a token is good
  for only about 15 to 30 s, 20 to 69 % of the check-ins go to review.
- **Spread over 15 s at 10% of a CPU:** none failed, a check-in took a median of 10 s (58 accepted,
  42 to review). Spread over 60 s (run before the change): median 0.1 s, none failed.
- **300 students at once at 10% of a CPU:** before, the server all but stopped (7 check-ins got
  through). Now none fail outright, but waits reach 45 to 55 s and 277 of 300 go to review.

## Waiting in line is not the student's fault (same day, owner's choice)
A check-in was judged with `clock.now()` taken inside the endpoint, after the wait. A request that
queued for 20 s therefore looked stale and went to review. The timing middleware (the outermost)
now stamps the moment a request reaches the server, and the check-in endpoint judges everything
(token freshness, whether a timed session had closed, the offline limit) as of that moment:
`now = clock.now() - waited`, with the credit capped at 60 s. The token window is unchanged
(15 s, plus or minus one window); a longer window would have let a relayed or replayed token
live longer for everybody. A queued offline check-in is unaffected.

## Not covered
The test machine is faster per core than Render and its database is local, so Neon's round
trips and the phones' networks are not in the numbers. The wait for a free CPU, not the
database, is now the limit: about 6 requests a second at 10% of a CPU.
