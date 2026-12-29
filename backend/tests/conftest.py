"""Shared fixtures.

Unit tests need nothing. Integration tests (tests/integration) need a Postgres database
whose name ends in "_test", given by ATTENDANZ_TEST_DATABASE_URL (or ATTENDANZ_DATABASE_URL).
Tables are emptied before every test, which is why other databases are refused.
"""

import base64
import os
from collections.abc import Iterator
from datetime import UTC, datetime
from pathlib import Path

import pytest
from alembic import command
from alembic.config import Config
from dotenv import dotenv_values
from sqlalchemy import Engine, create_engine, text
from sqlalchemy.engine import make_url
from sqlalchemy.exc import OperationalError

from attendanz.clock import FixedClock
from attendanz.config import Settings
from attendanz.db import Base

BACKEND = Path(__file__).resolve().parents[1]
# 09:00:05 UTC on the day this was written: an arbitrary, fixed "now" for every test.
T0 = datetime(2026, 12, 3, 9, 0, 5, tzinfo=UTC)


def make_settings(database_url: str = "postgresql+psycopg://unused@localhost/x_test") -> Settings:
    return Settings(
        _env_file=None,
        env="test",
        database_url=database_url,
        jwt_secret="test-jwt-secret-that-is-long-enough-123",
        session_secret_key=base64.b64encode(os.urandom(32)).decode(),
        log_level="WARNING",
        stats_flush_seconds=0,  # tests flush by hand
        # Staff recognition is off by default; the lecturer tests use a made-up domain.
        staff_email_domains=["staff.example.edu.ng"],
    )


@pytest.fixture
def clock() -> FixedClock:
    return FixedClock(T0)


@pytest.fixture(scope="session")
def database_url() -> str:
    dotenv = dotenv_values(BACKEND / ".env")
    url = (
        os.environ.get("ATTENDANZ_TEST_DATABASE_URL")
        or dotenv.get("ATTENDANZ_TEST_DATABASE_URL")
        or os.environ.get("ATTENDANZ_DATABASE_URL")
    )
    if not url:
        pytest.fail("set ATTENDANZ_TEST_DATABASE_URL to a Postgres database ending in _test")
    name = make_url(url).database or ""
    if not name.endswith("_test"):
        pytest.fail(f"refusing to run integration tests against database {name!r} (not *_test)")
    return url


@pytest.fixture(scope="session")
def engine(database_url: str) -> Iterator[Engine]:
    eng = create_engine(database_url)
    try:
        eng.connect().close()
    except OperationalError as exc:
        pytest.fail(f"cannot reach the test database: {exc.orig}")

    # Build the schema with the real migrations, so the migrations are tested too.
    previous = os.environ.get("ATTENDANZ_DATABASE_URL")
    os.environ["ATTENDANZ_DATABASE_URL"] = database_url
    try:
        from attendanz.config import get_settings

        get_settings.cache_clear()
        cfg = Config(str(BACKEND / "alembic.ini"))
        cfg.set_main_option("script_location", str(BACKEND / "migrations"))
        command.downgrade(cfg, "base")
        command.upgrade(cfg, "head")
    finally:
        if previous is None:
            os.environ.pop("ATTENDANZ_DATABASE_URL", None)
        else:
            os.environ["ATTENDANZ_DATABASE_URL"] = previous
        get_settings.cache_clear()
    yield eng
    eng.dispose()


@pytest.fixture
def clean_db(engine: Engine) -> Engine:
    tables = ", ".join(t.name for t in Base.metadata.sorted_tables)
    with engine.begin() as conn:
        conn.execute(text(f"TRUNCATE {tables} RESTART IDENTITY CASCADE"))
    return engine
