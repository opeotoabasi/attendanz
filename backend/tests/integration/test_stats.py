"""Counters and request timings (ADR 0034): numbers only, saved where they happen."""

import time
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any, cast

import pytest
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.exc import OperationalError
from sqlalchemy.orm import Session, sessionmaker

from attendanz.crypto.token import window_at
from attendanz.metrics import Event, RequestTimings, count_event
from attendanz.retention import purge_checkin_metadata
from tests.integration.conftest import REP, Api, Course, LiveSession
from tests.integration.test_photos_reviews import _decide, _test_checkin
from tests.phone import FakePhone

Ada = tuple[dict[str, str], FakePhone]


@pytest.fixture
def ada(api: Api) -> Ada:
    headers = api.sign_in("a.bello.csc2021045@student.oauife.edu.ng")
    phone = FakePhone()
    api.bind(headers, phone)
    return headers, phone


def _counter(api: Api, name: str) -> int:
    with api.engine.connect() as conn:
        return int(
            conn.execute(
                text("select coalesce(sum(count), 0) from daily_counters where name = :n"),
                {"n": name},
            ).scalar_one()
        )


def _timings(api: Api) -> RequestTimings:
    app = api.client.app
    assert isinstance(app, FastAPI)
    timings: RequestTimings = app.state.timings
    return timings


def _stat_rows(api: Api) -> dict[tuple[str, str], dict[str, int]]:
    with api.engine.connect() as conn:
        rows = conn.execute(text("select * from request_stats")).mappings().all()
    return {(r["route"], r["status_class"]): dict(r) for r in rows}


# --- daily counters --------------------------------------------------------------------------


def test_a_counter_adds_up_within_a_day_and_starts_over_the_next(api: Api) -> None:
    now = api.clock.now()
    with Session(api.engine) as db:
        count_event(db, "thing", now=now)
        count_event(db, "thing", 2, now=now)
        count_event(db, "thing", 0, now=now)  # nothing to add
        count_event(db, "thing", now=now + timedelta(days=1))
        db.commit()
    with api.engine.connect() as conn:
        rows = conn.execute(
            text("select day, count from daily_counters where name = 'thing' order by day")
        ).all()
    assert [(d.isoformat(), c) for d, c in rows] == [("2026-12-03", 3), ("2026-12-04", 1)]


def test_a_counter_rolled_back_with_its_transaction_is_not_counted(api: Api) -> None:
    with Session(api.engine) as db:
        count_event(db, "thing", now=api.clock.now())
        db.rollback()
    assert _counter(api, "thing") == 0


def test_rejected_check_ins_are_counted_by_reason(api: Api, session: LiveSession, ada: Ada) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=window_at(api.clock.now()))
    assert api.checkin(headers, item)[0]["status"] == "accepted"
    assert api.checkin(headers, item)[0]["reason"] == "replayed_nonce"
    r = api.client.post("/checkins", json={"checkins": [{"nonsense": 1}]}, headers=headers)
    assert r.json()["results"][0]["reason"] == "malformed"
    assert _counter(api, Event.CHECKIN_REJECTED_PREFIX + "replayed_nonce") == 1
    assert _counter(api, Event.CHECKIN_REJECTED_PREFIX + "malformed") == 1
    assert _counter(api, Event.CHECKIN_REJECTED_PREFIX + "bad_signature") == 0


def test_a_selfie_deleted_after_review_is_counted(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    assert _decide(api, course.assistant, res["checkin_id"], "match").status_code == 200
    assert _counter(api, Event.SELFIE_DELETED_REVIEWED) == 1
    assert _counter(api, Event.SELFIE_DELETED_EXPIRED) == 0


def test_a_selfie_deleted_after_a_week_is_counted(api: Api, course: Course, ada: Ada) -> None:
    _test_checkin(api, course, ada)
    api.clock.advance(seconds=8 * 24 * 3600)
    # A week on, the old login has expired: sign in again, as a rep opening the queue.
    assert api.client.get("/reviews", headers=api.sign_in(REP)).status_code == 200
    assert _counter(api, Event.SELFIE_DELETED_EXPIRED) == 1
    assert _counter(api, Event.SELFIE_DELETED_REVIEWED) == 0


def test_a_second_review_of_a_gone_selfie_counts_nothing_more(
    api: Api, course: Course, ada: Ada
) -> None:
    res = _test_checkin(api, course, ada)
    assert _decide(api, course.assistant, res["checkin_id"], "match").status_code == 200
    assert _decide(api, course.rep, res["checkin_id"], "match").status_code == 200
    assert _counter(api, Event.SELFIE_DELETED_REVIEWED) == 1


def test_clearing_ip_and_device_details_is_counted(
    api: Api, session: LiveSession, ada: Ada
) -> None:
    headers, phone = ada
    api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    later = api.clock.now() + timedelta(days=91)
    with Session(api.engine) as db:
        assert purge_checkin_metadata(db, later, 90) == 1
        assert purge_checkin_metadata(db, later, 90) == 0
    assert _counter(api, Event.CHECKIN_METADATA_CLEARED) == 1


# --- request timings -------------------------------------------------------------------------


def test_timings_are_saved_by_minute_and_route_and_add_up_across_saves(api: Api) -> None:
    api.client.get("/health")  # a ping: never timed
    api.client.post(
        "/auth/request-code", json={"email": "a.bello.csc2021045@student.oauife.edu.ng"}
    )
    api.client.post("/auth/request-code", json={"email": "t.ade.csc2021067@student.oauife.edu.ng"})
    secret_id = uuid.uuid4()
    assert api.client.get(f"/reviews/{secret_id}/selfie").status_code == 401
    assert api.client.get("/no-such-page").status_code == 404  # no route: not timed

    assert _timings(api).flush() == 2
    rows = _stat_rows(api)
    assert set(rows) == {
        ("POST /auth/request-code", "2xx"),
        ("GET /reviews/{checkin_id}/selfie", "4xx"),
    }
    sent = rows[("POST /auth/request-code", "2xx")]
    assert sent["count"] == 2
    assert sent["minute"] == datetime(2026, 12, 3, 9, 0, tzinfo=UTC)
    assert sent["total_ms"] >= 0
    assert sent["max_ms"] <= sent["total_ms"]
    buckets = ("le_50", "le_100", "le_250", "le_500", "le_1000", "over_1000")
    assert sum(sent[b] for b in buckets) == sent["count"]
    assert str(secret_id) not in " ".join(route for route, _ in rows)

    # Nothing new: nothing written. Then one more in the same minute adds to the same row.
    assert _timings(api).flush() == 0
    api.client.post(
        "/auth/request-code", json={"email": "a.bello.csc2021045@student.oauife.edu.ng"}
    )
    assert _timings(api).flush() == 1
    assert _stat_rows(api)[("POST /auth/request-code", "2xx")]["count"] == 3


def test_a_new_minute_gets_a_new_row(api: Api) -> None:
    api.client.post(
        "/auth/request-code", json={"email": "a.bello.csc2021045@student.oauife.edu.ng"}
    )
    api.clock.advance(seconds=120)
    api.client.post(
        "/auth/request-code", json={"email": "a.bello.csc2021045@student.oauife.edu.ng"}
    )
    assert _timings(api).flush() == 2
    with api.engine.connect() as conn:
        minutes = conn.execute(text("select minute from request_stats order by minute")).scalars()
        assert [m.astimezone(UTC).strftime("%H:%M") for m in minutes] == ["09:00", "09:02"]


class _Down:
    """A database that cannot be reached."""

    def __enter__(self) -> None:
        raise OperationalError("select 1", {}, Exception("connection refused"))

    def __exit__(self, *exc: object) -> None:
        return None


def test_timings_are_kept_for_the_next_try_when_the_database_is_down(api: Api) -> None:
    real = sessionmaker(bind=api.engine, expire_on_commit=False)
    calls = {"n": 0}

    def factory() -> Any:
        calls["n"] += 1
        return _Down() if calls["n"] == 1 else real()

    timings = RequestTimings(cast(Any, factory), flush_seconds=0, keep_days=30)
    now = api.clock.now()
    timings.record("GET /x", 200, 12.0, now)
    assert timings.flush() == 0  # database down: kept
    timings.record("GET /x", 200, 30.0, now)  # arrives while the first is waiting
    assert timings.flush() == 1
    row = _stat_rows(api)[("GET /x", "2xx")]
    assert (row["count"], row["total_ms"], row["max_ms"], row["le_50"]) == (2, 42, 30, 2)


def test_stopping_saves_what_is_left_and_the_background_thread_saves_on_its_own(
    api: Api,
) -> None:
    real = sessionmaker(bind=api.engine, expire_on_commit=False)
    now = api.clock.now()

    stopping = RequestTimings(real, flush_seconds=3600, keep_days=30)
    stopping.start()
    stopping.record("GET /stop", 200, 5.0, now)
    stopping.stop()
    assert ("GET /stop", "2xx") in _stat_rows(api)

    ticking = RequestTimings(real, flush_seconds=1, keep_days=30)
    ticking.start()
    ticking.record("GET /tick", 200, 5.0, now)
    deadline = time.monotonic() + 10
    while ("GET /tick", "2xx") not in _stat_rows(api) and time.monotonic() < deadline:
        time.sleep(0.2)
    ticking.stop()
    assert ("GET /tick", "2xx") in _stat_rows(api)


def test_old_per_minute_timings_are_deleted_by_the_retention_job(api: Api) -> None:
    from attendanz.metrics import prune_request_stats

    now = api.clock.now()
    real = sessionmaker(bind=api.engine, expire_on_commit=False)
    timings = RequestTimings(real, flush_seconds=0, keep_days=30)
    timings.record("GET /old", 200, 5.0, now - timedelta(days=31))
    timings.record("GET /new", 200, 5.0, now - timedelta(days=29))
    timings.flush()
    with Session(api.engine) as db:
        assert prune_request_stats(db, now, 30) == 1
        db.commit()
    assert {route for route, _ in _stat_rows(api)} == {"GET /new"}


def test_an_idle_app_and_a_health_ping_write_nothing(api: Api) -> None:
    """The free database sleeps when nothing uses it; pings must not wake it."""
    for _ in range(3):
        assert api.client.get("/health").status_code == 200
    assert _timings(api).flush() == 0
    assert _stat_rows(api) == {}
