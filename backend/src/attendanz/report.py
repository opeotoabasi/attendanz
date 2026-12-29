"""Reads the numbers: what the database already holds, plus the counters and request timings.

`uv run python -m attendanz.report` prints them. The admin screen (ADR 0034) uses the same
functions. Everything here is a total or a count: no names, no emails, no photos.

Times shown to people are Nigerian time (WAT, UTC+1, no daylight saving). The database keeps UTC.
"""

import argparse
import csv
import uuid
from dataclasses import dataclass
from datetime import UTC, date, datetime, time, timedelta, timezone
from pathlib import Path
from typing import Literal

from sqlalchemy import text
from sqlalchemy.orm import Session

from attendanz.metrics import BUCKET_EDGES_MS

WAT = timezone(timedelta(hours=1))
Basis = Literal["received", "client"]


@dataclass(frozen=True)
class Bucket:
    start: datetime
    total: int
    offline: int


@dataclass(frozen=True)
class Timing:
    """How the server answered: an average, a 95th percentile (the upper edge of the bucket
    it falls in; None means over a second), the slowest, and how many were slow or failed."""

    count: int
    avg_ms: float
    p95_ms: int | None
    max_ms: int
    slow: int  # took over a second
    errors: int  # answered with a 5xx


@dataclass(frozen=True)
class RouteTiming:
    route: str
    timing: Timing


@dataclass(frozen=True)
class TimingBucket:
    start: datetime
    timing: Timing


def wat_day_bounds(day: date) -> tuple[datetime, datetime]:
    """The start and end of a Nigerian calendar day, as UTC moments."""
    start = datetime.combine(day, time(0, 0), tzinfo=WAT).astimezone(UTC)
    return start, start + timedelta(days=1)


def p95_upper_bound(buckets: list[int]) -> int | None:
    """The upper edge, in ms, of the timing bucket that holds the 95th percentile; None when
    it is in the last bucket (over a second) or there is nothing."""
    total = sum(buckets)
    if total == 0:
        return None
    seen = 0
    for index, n in enumerate(buckets):
        seen += n
        if seen * 100 >= total * 95:
            return BUCKET_EDGES_MS[index] if index < len(BUCKET_EDGES_MS) else None
    return None


def _timing(count: int, total_ms: int, max_ms: int, buckets: list[int], errors: int) -> Timing:
    return Timing(
        count=count,
        avg_ms=round(total_ms / count, 1) if count else 0.0,
        p95_ms=p95_upper_bound(buckets),
        max_ms=max_ms,
        slow=buckets[-1],
        errors=errors,
    )


# --- check-ins over time -----------------------------------------------------------------------


def checkins_over_time(
    db: Session,
    *,
    start: datetime,
    end: datetime,
    minutes: int,
    session_id: uuid.UUID | None = None,
    basis: Basis = "received",
) -> list[Bucket]:
    """Check-ins per `minutes`-long bucket from `start` to `end`, empty buckets included.

    `received` is when the server got it. `client` is when the phone says the student
    checked in: it differs for offline check-ins, but phone clocks can be wrong."""
    if minutes < 1:
        raise ValueError("minutes must be at least 1")
    column = "received_at" if basis == "received" else "to_timestamp(client_timestamp_ms / 1000.0)"
    where_session = "and session_id = :session_id" if session_id else ""
    # The column and filter are fixed fragments chosen above, never user input.
    sql = text(
        f"select date_bin(make_interval(mins => :minutes), {column}, :start) as bucket, "  # noqa: S608
        f"count(*) as total, count(*) filter (where offline) as offline "
        f"from checkins where {column} >= :start and {column} < :end {where_session} "
        f"group by bucket order by bucket"
    )
    params: dict[str, object] = {"minutes": minutes, "start": start, "end": end}
    if session_id:
        params["session_id"] = session_id
    found = {row[0]: (int(row[1]), int(row[2])) for row in db.execute(sql, params)}
    out: list[Bucket] = []
    step = timedelta(minutes=minutes)
    cursor = start
    while cursor < end:
        total, offline = found.get(cursor, (0, 0))
        out.append(Bucket(cursor, total, offline))
        cursor += step
    return out


def session_arrivals(
    db: Session, session_id: uuid.UUID, *, now: datetime, minutes: int = 1
) -> list[Bucket]:
    """How a class arrived: check-ins per bucket counted from when the session started."""
    row = db.execute(
        text("select started_at, ended_at from sessions where id = :id"), {"id": session_id}
    ).one_or_none()
    if row is None:
        return []
    started, ended = row
    last = db.execute(
        text("select max(received_at) from checkins where session_id = :id"), {"id": session_id}
    ).scalar()
    end = max(x for x in (ended, last, started) if x is not None) + timedelta(minutes=minutes)
    return checkins_over_time(
        db,
        start=started,
        end=min(end, now + timedelta(minutes=minutes)),
        minutes=minutes,
        session_id=session_id,
    )


# --- how fast the server answers -----------------------------------------------------------------

_BY_ROUTE_SQL = (
    "select route, sum(count), sum(total_ms), max(max_ms), sum(le_50), sum(le_100), "
    "sum(le_250), sum(le_500), sum(le_1000), sum(over_1000), "
    "coalesce(sum(count) filter (where status_class = '5xx'), 0) "
    "from request_stats where minute >= :start and minute < :end "
    "group by route order by sum(count) desc"
)
_OVER_TIME_SQL = (
    "select date_bin(make_interval(mins => :minutes), minute, :start) as bucket, "
    "sum(count), sum(total_ms), max(max_ms), sum(le_50), sum(le_100), "
    "sum(le_250), sum(le_500), sum(le_1000), sum(over_1000), "
    "coalesce(sum(count) filter (where status_class = '5xx'), 0) "
    "from request_stats where minute >= :start and minute < :end "
    "group by bucket order by bucket"
)


def _from_sums(row: tuple[object, ...]) -> Timing:
    count, total_ms, max_ms, *rest = (int(x or 0) for x in row)  # type: ignore[call-overload]
    *buckets, errors = rest
    return _timing(count, total_ms, max_ms, buckets, errors)


def response_times_by_route(db: Session, *, start: datetime, end: datetime) -> list[RouteTiming]:
    rows = db.execute(text(_BY_ROUTE_SQL), {"start": start, "end": end}).all()
    return [RouteTiming(r[0], _from_sums(tuple(r[1:]))) for r in rows]


def response_times_over_time(
    db: Session, *, start: datetime, end: datetime, minutes: int
) -> list[TimingBucket]:
    """All routes together, per `minutes`-long bucket; empty buckets are left out."""
    rows = db.execute(text(_OVER_TIME_SQL), {"minutes": minutes, "start": start, "end": end}).all()
    return [TimingBucket(r[0], _from_sums(tuple(r[1:]))) for r in rows]


# --- totals ---------------------------------------------------------------------------------------


def _one(db: Session, sql: str, **params: object) -> int:
    return int(db.execute(text(sql), params).scalar() or 0)


def _grouped(db: Session, sql: str, **params: object) -> list[tuple[str, int]]:
    return [(str(k), int(v)) for k, v in db.execute(text(sql), params).all()]


def overview(db: Session, now: datetime) -> list[tuple[str, int | float]]:
    """Totals, in the order they are shown."""
    week = now - timedelta(days=7)
    day = now - timedelta(days=1)
    out: list[tuple[str, int | float]] = [
        ("users", _one(db, "select count(*) from users")),
        (
            "users joined, last 7 days",
            _one(db, "select count(*) from users where created_at >= :t", t=week),
        ),
        (
            "users active, last 7 days",
            _one(
                db,
                "select count(distinct user_id) from refresh_tokens where created_at >= :t",
                t=week,
            ),
        ),
    ]
    out += [
        (f"users: {k}", v)
        for k, v in _grouped(db, "select role, count(*) from users group by role order by role")
    ]
    out += [
        ("classes", _one(db, "select count(*) from classes")),
        ("courses", _one(db, "select count(*) from courses")),
        ("sessions", _one(db, "select count(*) from sessions")),
        (
            "sessions, last 7 days",
            _one(db, "select count(*) from sessions where started_at >= :t", t=week),
        ),
        ("check-ins", _one(db, "select count(*) from checkins")),
        (
            "check-ins, last 24 hours",
            _one(db, "select count(*) from checkins where received_at >= :t", t=day),
        ),
        ("check-ins sent offline", _one(db, "select count(*) from checkins where offline")),
    ]
    out += [
        (f"check-ins: {k}", v)
        for k, v in _grouped(
            db, "select status, count(*) from checkins group by status order by status"
        )
    ]
    out += [
        (
            "check-ins marked by hand",
            _one(db, "select count(*) from checkins where marked_by_id is not null"),
        ),
        ("reviews", _one(db, "select count(*) from reviews where decided_at is not null")),
    ]
    out += [
        (f"reviews: {k}", v)
        for k, v in _grouped(
            db,
            "select verdict, count(*) from reviews where decided_at is not null "
            "group by verdict order by verdict",
        )
    ]
    median = db.execute(
        text(
            "select percentile_cont(0.5) within group "
            "(order by extract(epoch from r.decided_at - c.received_at)) "
            "from reviews r join checkins c on c.id = r.checkin_id where r.decided_at is not null"
        )
    ).scalar()
    if median is not None:
        out.append(
            ("reviews: median minutes from check-in to decision", round(float(median) / 60, 1))
        )
    out += [
        ("selfies waiting right now", _one(db, "select count(*) from selfies")),
        ("sign-in codes sent", _one(db, "select count(*) from otp_codes")),
        (
            "sign-in codes used",
            _one(db, "select count(*) from otp_codes where used_at is not null"),
        ),
        ("wrong code entries", _one(db, "select coalesce(sum(attempts), 0) from otp_codes")),
    ]
    out += [
        (f"devices: {k}", v)
        for k, v in _grouped(
            db, "select status, count(*) from devices group by status order by status"
        )
    ]
    out += [
        (f"payments: {k}", v)
        for k, v in _grouped(
            db, "select status, count(*) from payments group by status order by status"
        )
    ]
    return out


def counters(db: Session, *, first: date, last: date) -> dict[str, dict[date, int]]:
    """Daily counters (deletions, rejected check-ins) from `first` to `last` (UTC days)."""
    found: dict[str, dict[date, int]] = {}
    rows = db.execute(
        text(
            "select name, day, count from daily_counters "
            "where day >= :a and day <= :b order by name, day"
        ),
        {"a": first, "b": last},
    ).all()
    for name, day, count in rows:
        found.setdefault(name, {})[day] = int(count)
    return found


# --- the command ----------------------------------------------------------------------------------


def _bar(n: int, biggest: int, width: int = 30) -> str:
    return "#" * (0 if biggest == 0 else max(1, round(width * n / biggest)) if n else 0)


def _fmt_time(moment: datetime) -> str:
    return moment.astimezone(WAT).strftime("%H:%M")


def _fmt_timing(t: Timing) -> str:
    p95 = "over 1000" if t.p95_ms is None else f"<= {t.p95_ms}"
    return (
        f"{t.count:>7}  avg {t.avg_ms:>7.1f} ms  p95 {p95:>10} ms  "
        f"max {t.max_ms:>6} ms  slow {t.slow:>5}  errors {t.errors:>4}"
    )


def _write_csv(folder: Path, name: str, header: list[str], rows: list[list[object]]) -> None:
    with (folder / name).open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(header)
        writer.writerows(rows)


def main(argv: list[str] | None = None, *, now: datetime | None = None) -> None:
    from sqlalchemy import create_engine
    from sqlalchemy.orm import sessionmaker

    from attendanz.clock import SystemClock
    from attendanz.config import get_settings

    parser = argparse.ArgumentParser(prog="python -m attendanz.report", description=__doc__)
    parser.add_argument(
        "--day",
        type=date.fromisoformat,
        help="Nigerian day for the charts (YYYY-MM-DD); default today",
    )
    parser.add_argument(
        "--days", type=int, default=7, help="how many days back for timings and counters"
    )
    parser.add_argument("--interval", type=int, default=30, help="minutes per bucket")
    parser.add_argument(
        "--session", type=uuid.UUID, help="also show how this session's class arrived, per minute"
    )
    parser.add_argument("--basis", choices=["received", "client"], default="received")
    parser.add_argument(
        "--csv", type=Path, help="also write everything as CSV files into this folder"
    )
    args = parser.parse_args(argv)

    now = now or SystemClock().now()
    day = args.day or now.astimezone(WAT).date()
    day_start, day_end = wat_day_bounds(day)
    since = now - timedelta(days=args.days)
    engine = create_engine(str(get_settings().database_url))
    with sessionmaker(engine)() as db:
        totals = overview(db, now)
        buckets = checkins_over_time(
            db,
            start=day_start,
            end=min(day_end, now + timedelta(minutes=args.interval)),
            minutes=args.interval,
            basis=args.basis,
        )
        by_route = response_times_by_route(db, start=since, end=now)
        timing_buckets = response_times_over_time(
            db, start=day_start, end=day_end, minutes=args.interval
        )
        kept = counters(db, first=since.date(), last=now.date())
        arrivals = session_arrivals(db, args.session, now=now) if args.session else []

    print(f"== Totals (now {now.astimezone(WAT):%Y-%m-%d %H:%M} WAT)")
    for label, value in totals:
        print(f"  {label:<52} {value}")

    biggest = max((b.total for b in buckets), default=0)
    print(f"\n== Check-ins per {args.interval} minutes on {day} ({args.basis} time, WAT)")
    shown = [b for b in buckets if b.total]
    for b in shown or []:
        bar = _bar(b.total, biggest)
        print(f"  {_fmt_time(b.start)}  {b.total:>5}  (offline {b.offline:>3})  {bar}")
    if not shown:
        print("  none")

    print(f"\n== How fast the server answered, last {args.days} days, by route")
    for r in by_route:
        print(f"  {r.route:<46}{_fmt_timing(r.timing)}")
    if not by_route:
        print("  nothing recorded yet")
    print(f"\n== Answer times per {args.interval} minutes on {day} (all routes, WAT)")
    for tb in timing_buckets:
        print(f"  {_fmt_time(tb.start)} {_fmt_timing(tb.timing)}")
    if not timing_buckets:
        print("  nothing recorded")

    print(f"\n== Counters, last {args.days} days (UTC days)")
    for name, per_day in kept.items():
        days = ", ".join(f"{d:%m-%d}: {n}" for d, n in per_day.items())
        print(f"  {name:<46}{sum(per_day.values()):>7}   ({days})")
    if not kept:
        print("  nothing counted yet")

    if args.session:
        print(f"\n== How session {args.session} arrived, per minute from its start")
        top = max((b.total for b in arrivals), default=0)
        for i, b in enumerate(arrivals):
            print(f"  +{i:>3} min  {b.total:>4}  {_bar(b.total, top)}")

    if args.csv:
        args.csv.mkdir(parents=True, exist_ok=True)
        _write_csv(args.csv, "totals.csv", ["what", "value"], [[a, b] for a, b in totals])
        _write_csv(
            args.csv,
            "checkins_over_time.csv",
            ["start_wat", "checkins", "offline"],
            [[b.start.astimezone(WAT).isoformat(), b.total, b.offline] for b in buckets],
        )
        _write_csv(
            args.csv,
            "response_by_route.csv",
            ["route", "count", "avg_ms", "p95_ms", "max_ms", "slow", "errors"],
            [
                [
                    r.route,
                    r.timing.count,
                    r.timing.avg_ms,
                    r.timing.p95_ms,
                    r.timing.max_ms,
                    r.timing.slow,
                    r.timing.errors,
                ]
                for r in by_route
            ],
        )
        _write_csv(
            args.csv,
            "response_over_time.csv",
            ["start_wat", "count", "avg_ms", "p95_ms", "max_ms", "slow", "errors"],
            [
                [
                    t.start.astimezone(WAT).isoformat(),
                    t.timing.count,
                    t.timing.avg_ms,
                    t.timing.p95_ms,
                    t.timing.max_ms,
                    t.timing.slow,
                    t.timing.errors,
                ]
                for t in timing_buckets
            ],
        )
        _write_csv(
            args.csv,
            "counters.csv",
            ["name", "day_utc", "count"],
            [[n, d.isoformat(), c] for n, per in kept.items() for d, c in per.items()],
        )
        print(f"\nCSV files written to {args.csv}")


if __name__ == "__main__":
    main()
