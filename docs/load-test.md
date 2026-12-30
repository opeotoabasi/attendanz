# Load test: a class checking in at once

`backend/tests/load/loadtest.py` fires a burst of check-ins at a running server. It is not part
of the test suite and never runs in CI. Run it only against a throw-away database.

## What it does
Signs in a rep and N made-up students through the real endpoints (the server's console mailer
writes each code to a log file the script reads), binds one made-up phone to each student, then
for each round starts an Open-tier session and has every student read the open classes and check
in, all at once or spread over `--spread` seconds. It prints median, 95 % and slowest time per
kind of request and how the check-ins came out.

## Running it (what we did on 2026-12-30)
1. A scratch schema in the local test database (never Neon, never a database with real data):
   `create schema attendanz_load;` and set
   `ATTENDANZ_DATABASE_URL=<test url>?options=-csearch_path=attendanz_load`, then `alembic upgrade head`.
   (The local role cannot create databases. Leave `public` off the search path, or the
   migration finds the test database's tables and does nothing.)
2. The server with only that environment, limited like the free host:
   `systemd-run --user --scope -p CPUQuota=10% -p MemoryMax=512M uvicorn attendanz.main:app --port 8123 > server.log`
   (no SMTP settings, so the console mailer is used).
3. `cd backend && ATTENDANZ_DATABASE_URL=<same> uv run python -m tests.load.loadtest --base http://127.0.0.1:8123 --mail-log server.log --students 100 --rounds 3 [--spread 60]`
4. Stop the server and `drop schema attendanz_load cascade`.

## What it cannot tell you
Neon's round trips, the phones' networks and TLS are not simulated, and this laptop is faster per
core than Render's free instance. Treat the numbers as the shape of the problem, not a promise.
See ADR 0036 for what the first run found.
