# 0034: Statistics, and the database on Neon

Date: 2026-12-30. Status: accepted (owner asked for "every little stat" and a hidden admin
screen). Part 1 (the numbers) is built; part 2 (admin password and endpoint) is ADR 0035;
part 3 (the screen in the app) follows.

## Context
The owner wants to see how the service is used: check-ins per 30 minutes or per minute,
average response time, deletions, and so on. Much of it is already in the tables. Three
things are recorded nowhere: deletions, rejected check-ins (ADR 0004 says "logged", but only
to the log), and how fast the server answers.

## Decision
- **Numbers only.** Nothing here identifies a person. Daily counters (`daily_counters`:
  day, name, count) and per-minute request timings (`request_stats`: minute, route pattern,
  kind of answer, count, total and slowest milliseconds, and six time buckets). The route is the
  pattern (`/sessions/{session_id}`), never the real address. No user, email, IP or device.
- **Counters are written inside the transaction they describe** (`metrics.count_event`), so a
  rolled-back deletion is not counted. Counted: selfies deleted after review or after a week,
  check-ins rejected (by reason, including malformed), IP and device details cleared, unapproved
  accounts and demo classes deleted.
- **Request timings are buffered in memory and saved every 30 seconds** (and on shutdown), one
  upsert per minute, route and kind. A crash can lose the last 30 seconds. If the database is
  unreachable they are kept for the next try (at most 5000 groups; more are dropped).
- **`/health` and requests that matched no route are never timed.** Pings and scanners must not
  wake the free database: Neon's free plan gives 100 compute-hours a month and sleeps after
  5 minutes, and a write every 5 minutes would keep it awake all month.
- Per-minute timings are deleted after 30 days (`stats_keep_days`), by the retention job and
  at most every six hours while the server runs. Counters are kept.
- **Check-ins over time** come from the check-in table (`received_at`, or the phone's own time
  for offline ones), in any bucket size, for a day or one session counted from its start.
- `python -m attendanz.report` prints everything and can write CSV files. The same functions
  will feed the admin endpoint.
- Times are shown in Nigerian time (WAT); the database keeps UTC. Counter days are UTC days.

## What it cannot show
- The server only times its own work. A sleeping Render server's wake-up (about a minute) and
  a student's slow network are invisible to it. An uptime monitor sees them from outside.
- No per-student usage and no app analytics: that would be new personal data (asked first).

## The database moved to Neon (2026-12-30)
Render's free database expires 30 days after creation and has no backups. The data (21 tables,
45 rows) was copied to a Neon project in Frankfurt, on the same Postgres version (18), and row
counts were compared table by table. `render.yaml` no longer ties `ATTENDANZ_DATABASE_URL` to
Render's database: the address is set in Render's dashboard (`sync: false`). Neon is listed in
docs/data-inventory.md. Backups are still the owner's own dumps; Neon's free history is short.

## Consequences
- No new library. Two small tables, one migration (`d5b1e8a3c7f2`), run when the server starts.
- A counter write is one extra statement where something is deleted or rejected.
- Neon is a second provider holding personal data, outside Nigeria; the privacy notice must say so.
