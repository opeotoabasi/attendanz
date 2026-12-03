# Backend

Python 3.12, FastAPI, SQLAlchemy 2.0, Alembic, PostgreSQL 16. Managed with
[uv](https://docs.astral.sh/uv/).

## First-time setup

```bash
cd backend
uv sync                      # creates .venv and installs everything
cp .env.example .env         # then fill in the CHANGE_ME values
```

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
uv run pytest                                # tests
uv run ruff check . && uv run ruff format .  # lint and format
uv run mypy src tests                        # type checks
uv run alembic revision --autogenerate -m "describe change"   # new migration
```

API docs (development only): http://localhost:8000/docs
