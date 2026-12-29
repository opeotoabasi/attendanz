"""The report: check-ins over time, answer times, totals and the command (ADR 0034)."""

import csv
import os
import uuid
from datetime import UTC, date, datetime, timedelta
from pathlib import Path

import pytest
from sqlalchemy import text
from sqlalchemy.orm import Session

from attendanz import report
from attendanz.metrics import count_event
from attendanz.models import Checkin, CheckinStatus, User, UserRole
from tests.conftest import T0, make_settings
from tests.integration.conftest import Api, LiveSession

BASE = datetime(2026, 12, 3, 9, 0, tzinfo=UTC)
M = timedelta(minutes=1)


def _seed(
    api: Api, session: LiveSession, moments: list[tuple[datetime, bool, datetime | None]]
) -> None:
    """One more student per moment: (received at, sent offline, when the phone says it was)."""
    with Session(api.engine) as db:
        for i, (received, offline, client) in enumerate(moments):
            user = User(email=f"seed{i}@example.test", role=UserRole.STUDENT)
            db.add(user)
            db.flush()
            db.add(
                Checkin(
                    session_id=session.id,
                    user_id=user.id,
                    device_id=None,
                    window=0,
                    client_timestamp_ms=int((client or received).timestamp() * 1000),
                    received_at=received,
                    signals=[],
                    proven_signals=[],
                    nonce=os.urandom(16),
                    offline=offline,
                    flags=[],
                    score=100,
                    status=CheckinStatus.ACCEPTED,
                )
            )
        db.commit()


def _totals(buckets: list[report.Bucket]) -> list[int]:
    return [b.total for b in buckets]


# The person who starts a session is present at once (ADR 0023): a check-in at 09:00:05 (T0)
# is in every session these tests start, and it is counted like any other.


def test_checkins_per_30_minutes_include_empty_buckets(api: Api, session: LiveSession) -> None:
    _seed(
        api,
        session,
        [
            (BASE + 5 * M, False, None),
            (BASE + 20 * M, False, None),
            (BASE + 40 * M, False, None),
            (BASE + 70 * M, True, None),
        ],
    )
    with Session(api.engine) as db:
        buckets = report.checkins_over_time(
            db, start=BASE, end=BASE + 120 * M, minutes=30, session_id=session.id
        )
    assert [b.start for b in buckets] == [BASE + n * 30 * M for n in range(4)]
    assert _totals(buckets) == [3, 1, 1, 0]  # 09:00 holds the starter and two students
    assert [b.offline for b in buckets] == [0, 0, 1, 0]


def test_checkins_per_minute_and_only_for_the_session_asked_for(
    api: Api, session: LiveSession
) -> None:
    _seed(
        api,
        session,
        [
            (BASE + M + timedelta(seconds=10), False, None),
            (BASE + M + timedelta(seconds=50), False, None),
            (BASE + 7 * M, False, None),
        ],
    )
    with Session(api.engine) as db:
        one_minute = report.checkins_over_time(
            db, start=BASE, end=BASE + 10 * M, minutes=1, session_id=session.id
        )
        elsewhere = report.checkins_over_time(
            db, start=BASE, end=BASE + 10 * M, minutes=1, session_id=uuid.UUID(int=1)
        )
    assert len(one_minute) == 10
    assert _totals(one_minute) == [1, 2, 0, 0, 0, 0, 0, 1, 0, 0]  # the starter is in minute 0
    assert sum(_totals(elsewhere)) == 0


def test_offline_check_ins_can_be_counted_by_when_the_phone_says_they_happened(
    api: Api, session: LiveSession
) -> None:
    _seed(api, session, [(BASE + 70 * M, True, BASE + 10 * M)])
    with Session(api.engine) as db:
        by_server = report.checkins_over_time(db, start=BASE, end=BASE + 90 * M, minutes=30)
        by_phone = report.checkins_over_time(
            db, start=BASE, end=BASE + 90 * M, minutes=30, basis="client"
        )
    assert [b.offline for b in by_server] == [0, 0, 1]
    assert [b.offline for b in by_phone] == [1, 0, 0]


def test_how_a_class_arrived_counts_from_when_the_session_started(
    api: Api, session: LiveSession
) -> None:
    _seed(
        api,
        session,
        [
            (T0 + timedelta(seconds=30), False, None),
            (T0 + timedelta(seconds=70), False, None),
            (T0 + timedelta(seconds=75), False, None),
            (T0 + 5 * M, False, None),
        ],
    )
    with Session(api.engine) as db:
        arrivals = report.session_arrivals(db, session.id, now=T0 + 60 * M)
    assert _totals(arrivals) == [2, 2, 0, 0, 0, 1]
    assert arrivals[0].start == T0
    with Session(api.engine) as db:
        assert report.session_arrivals(db, uuid.UUID(int=1), now=T0) == []


def _stat(db: Session, minute: datetime, route: str, status: str, *vals: int) -> None:
    db.execute(
        text(
            "insert into request_stats (minute, route, status_class, count, total_ms, max_ms, "
            "le_50, le_100, le_250, le_500, le_1000, over_1000) values "
            "(:m, :r, :s, :a, :b, :c, :d, :e, :f, :g, :h, :i)"
        ),
        dict(zip("abcdefghi", vals, strict=True)) | {"m": minute, "r": route, "s": status},
    )


def test_answer_times_by_route_and_over_time(api: Api) -> None:
    with Session(api.engine) as db:
        _stat(db, BASE, "POST /checkins", "2xx", 10, 500, 200, 5, 3, 2, 0, 0, 0)
        _stat(db, BASE, "POST /checkins", "5xx", 1, 2000, 2000, 0, 0, 0, 0, 0, 1)
        _stat(
            db,
            BASE + 40 * M,
            "GET /sessions/{session_id}/arrivals",
            "2xx",
            4,
            80,
            40,
            4,
            0,
            0,
            0,
            0,
            0,
        )
        db.commit()
        by_route = report.response_times_by_route(db, start=BASE, end=BASE + 120 * M)
        over_time = report.response_times_over_time(db, start=BASE, end=BASE + 120 * M, minutes=30)

    checkins, arrivals = by_route  # busiest first
    assert checkins.route == "POST /checkins"
    assert checkins.timing == report.Timing(
        count=11, avg_ms=227.3, p95_ms=None, max_ms=2000, slow=1, errors=1
    )
    assert arrivals.timing == report.Timing(
        count=4, avg_ms=20.0, p95_ms=50, max_ms=40, slow=0, errors=0
    )
    assert [(b.start, b.timing.count, b.timing.errors) for b in over_time] == [
        (BASE, 11, 1),
        (BASE + 30 * M, 4, 0),
    ]


def test_timings_outside_the_asked_for_period_are_left_out(api: Api) -> None:
    with Session(api.engine) as db:
        _stat(db, BASE - 2 * M, "GET /before", "2xx", 1, 5, 5, 1, 0, 0, 0, 0, 0)
        db.commit()
        assert report.response_times_by_route(db, start=BASE, end=BASE + 10 * M) == []


def test_totals_count_what_is_there(api: Api, session: LiveSession) -> None:
    _seed(api, session, [(BASE + 5 * M, False, None), (BASE + 9 * M, True, None)])
    with Session(api.engine) as db:
        shown = dict(report.overview(db, BASE + 60 * M))
        real = db.execute(text("select count(*) from checkins")).scalar_one()
        users = db.execute(text("select count(*) from users")).scalar_one()
    assert shown["check-ins"] == real == 3
    assert shown["check-ins sent offline"] == 1
    assert shown["check-ins: accepted"] == 3
    assert shown["users"] == users
    assert shown["selfies waiting right now"] == 0
    assert all(isinstance(v, int | float) for v in shown.values())


def test_counters_between_two_days(api: Api) -> None:
    with Session(api.engine) as db:
        count_event(db, "a_thing", 2, now=BASE)
        count_event(db, "a_thing", now=BASE + timedelta(days=1))
        count_event(db, "a_thing", now=BASE + timedelta(days=9))  # outside
        count_event(db, "other", now=BASE)
        db.commit()
        found = report.counters(db, first=date(2026, 12, 3), last=date(2026, 12, 5))
    assert found == {
        "a_thing": {date(2026, 12, 3): 2, date(2026, 12, 4): 1},
        "other": {date(2026, 12, 3): 1},
    }


def test_a_nigerian_day_runs_from_11pm_utc_to_11pm_utc() -> None:
    start, end = report.wat_day_bounds(date(2026, 12, 3))
    assert start == datetime(2026, 12, 2, 23, 0, tzinfo=UTC)
    assert end == datetime(2026, 12, 3, 23, 0, tzinfo=UTC)


def test_the_command_prints_the_numbers_and_writes_csv_files(
    api: Api,
    session: LiveSession,
    monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
    tmp_path: Path,
) -> None:
    _seed(api, session, [(BASE + 5 * M, False, None), (BASE + 40 * M, False, None)])
    with Session(api.engine) as db:
        _stat(db, BASE, "POST /checkins", "2xx", 2, 60, 40, 1, 1, 0, 0, 0, 0)
        count_event(db, "selfie_deleted_expired", 3, now=BASE)
        db.commit()
    monkeypatch.setattr(
        "attendanz.config.get_settings",
        lambda: make_settings(api.settings.database_url.unicode_string()),
    )

    report.main(
        ["--day", "2026-12-03", "--interval", "30", "--csv", str(tmp_path)], now=BASE + 180 * M
    )
    out = capsys.readouterr().out
    assert "Check-ins per 30 minutes on 2026-12-03" in out
    assert "10:00" in out and "10:30" in out  # 09:00 and 09:30 UTC, shown in Nigerian time
    assert "POST /checkins" in out
    assert "selfie_deleted_expired" in out

    with (tmp_path / "checkins_over_time.csv").open(encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    assert sum(int(r["checkins"]) for r in rows) == 3  # the starter and the two students
    assert {p.name for p in tmp_path.iterdir()} == {
        "totals.csv",
        "checkins_over_time.csv",
        "response_by_route.csv",
        "response_over_time.csv",
        "counters.csv",
    }
