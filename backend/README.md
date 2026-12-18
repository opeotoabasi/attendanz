# Backend

Python 3.12, FastAPI, SQLAlchemy 2.0, Alembic, PostgreSQL 16. Managed with
[uv](https://docs.astral.sh/uv/).

## First-time setup

```bash
cd backend
uv sync                      # creates .venv and installs everything
cp .env.example .env         # then fill in the CHANGE_ME values
git config core.hooksPath .githooks   # turn on the pre-push check (once per clone)
```

The pre-push hook runs the same checks as CI (format, lint, types, tests) on a clean copy
of the commits you are pushing, and blocks the push if any fail. It takes under a minute.
Without a test database set up it runs the unit tests only. Emergency bypass:
`git push --no-verify` (CI still runs on GitHub).

### Database setup (local Postgres)

Run once. `sudo` is needed to act as the `postgres` superuser:

```bash
sudo -u postgres psql <<'SQL'
CREATE ROLE attendanz LOGIN PASSWORD 'choose-a-password' CREATEDB;
CREATE DATABASE attendanz_dev  OWNER attendanz;
CREATE DATABASE attendanz_test OWNER attendanz;
SQL
```

Put the same password in `ATTENDANZ_DATABASE_URL` in `.env`, then:

```bash
uv run alembic upgrade head
```

## Everyday commands

```bash
uv run uvicorn attendanz.main:app --reload   # run the API on http://localhost:8000
uv run pytest                                # all tests (needs the test database, below)
uv run pytest tests/unit                     # unit tests only, no database needed
uv run ruff check . && uv run ruff format .  # lint and format
uv run mypy src tests scripts                # type checks
uv run alembic revision --autogenerate -m "describe change"   # new migration
uv run python -m attendanz.retention         # clear check-in IP/user agent older than 90 days
```

API docs (development only): http://localhost:8000/docs

In development, sign-in codes are printed to the terminal running the API (no email is
sent). In production the app refuses to start without an email provider: Brevo over SMTP or,
where SMTP ports are blocked (Render's free tier), Brevo's HTTPS API (ADR 0012, ADR 0032).

### Tests

Integration tests need `ATTENDANZ_TEST_DATABASE_URL` (in `.env` or the environment)
pointing at a Postgres database whose name ends in `_test`. They rebuild its schema with the
migrations and **empty every table before each test**, which is why any other database is
refused.

## Layout

```
src/attendanz/
  crypto/token.py       rotating token: derive, freshness (pure, no I/O)
  crypto/signature.py   canonical signed bytes, ECDSA P-256 verification (pure)
  crypto/secretbox.py   AES-GCM for session secrets at rest
  checkins/service.py   the check-in pipeline: reject vs review (ADR 0004)
  scoring.py            fixed-rule scoring stub (real scoring in Phase 3)
  auth/                 one-time codes, access/refresh tokens
  identity.py           school email -> student/staff, matric number
  api/                  HTTP routes
  models.py             database tables
  retention.py          deletes personal data past its retention period
scripts/make_test_vectors.py   regenerates docs/test-vectors (shared with Android)
tests/phone.py                 a software "phone" that signs check-ins like the real app
```

## Sending sign-in codes by email (Brevo)

In development nothing is emailed: codes appear in the server's terminal. To send real
emails (ADR 0012):

1. Create a free Brevo account.
2. Under **Senders, domains & dedicated IPs**, add the project's domain and publish the
   DNS records Brevo shows (DKIM, and the SPF/DMARC advice). Until a domain is verified, a
   single verified sender address works for testing, but expect emails in spam.
3. Under **SMTP & API → SMTP**, create an SMTP key.
4. Put the settings in `backend/.env` (see `.env.example`: `ATTENDANZ_SMTP_HOST`, `_PORT`,
   `_USERNAME`, `_PASSWORD`, `ATTENDANZ_MAIL_FROM`). Never commit them.
5. Restart the server, request a code for your own school address, and check that it
   arrives (and not in spam).

The free plan sends 300 emails a day.
