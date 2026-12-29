"""The stats screen's endpoints (ADR 0035). Two locks: the account is on the server's list,
and it holds a pass that a correct admin password buys. Everything returned is a count, a
total or a timing: no names, emails or photos."""

import uuid
from datetime import date, datetime, timedelta
from math import ceil
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException, Query, status
from pydantic import BaseModel, Field

from attendanz import admin, report
from attendanz.auth.tokens import InvalidAccessToken, decode_admin_pass
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser
from attendanz.models import User

router = APIRouter(prefix="/admin", tags=["admin"])

COUNTER_DAYS = 14  # how many days of daily counters the screen gets


class UnlockBody(BaseModel):
    password: str = Field(min_length=1, max_length=200)


class UnlockOut(BaseModel):
    token: str
    expires_in: int  # seconds


class StatOut(BaseModel):
    label: str
    value: int | float


class BucketOut(BaseModel):
    start: datetime
    total: int
    offline: int


class TimingOut(BaseModel):
    count: int
    avg_ms: float
    p95_ms: int | None  # None: over a second
    max_ms: int
    slow: int
    errors: int


class RouteTimingOut(TimingOut):
    route: str


class TimingBucketOut(TimingOut):
    start: datetime


class CounterOut(BaseModel):
    day: date
    count: int


class StatsOut(BaseModel):
    generated_at: datetime
    day: date  # the Nigerian day the check-in and timing numbers cover
    interval_minutes: int
    overview: list[StatOut]
    checkins: list[BucketOut]
    routes: list[RouteTimingOut]
    timings: list[TimingBucketOut]
    counters: dict[str, list[CounterOut]]


@router.post("/unlock")
def unlock(
    body: UnlockBody, db: DB, settings: AppSettings, clock: AppClock, user: CurrentUser
) -> UnlockOut:
    now = clock.now()
    try:
        token = admin.unlock(db, settings, now, user, body.password)
    except admin.NotAdmin:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "not found") from None
    except admin.Locked:
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "too many wrong passwords; try again later",
            headers={"Retry-After": str(settings.admin_lockout_minutes * 60)},
        ) from None
    except admin.WrongPassword:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "wrong password") from None
    db.commit()
    return UnlockOut(token=token, expires_in=settings.admin_pass_minutes * 60)


def require_admin(
    user: CurrentUser,
    settings: AppSettings,
    clock: AppClock,
    x_admin_pass: Annotated[str | None, Header()] = None,
) -> User:
    if not admin.is_admin(settings, user):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "not found")
    # 403, not 401: a 401 would make the app try to refresh the sign-in.
    needed = HTTPException(status.HTTP_403_FORBIDDEN, "admin_pass_required")
    if not x_admin_pass:
        raise needed
    try:
        holder = decode_admin_pass(x_admin_pass, settings, clock.now())
    except InvalidAccessToken:
        raise needed from None
    if holder != str(user.id):
        raise needed
    return user


Admin = Annotated[User, Depends(require_admin)]


def _end_of_data(start: datetime, end: datetime, now: datetime, minutes: int) -> datetime:
    """For today, stop at the end of the bucket that holds `now`: no row of future zeros."""
    if now >= end:
        return end
    step = timedelta(minutes=minutes)
    return min(end, start + ceil((now - start + timedelta(microseconds=1)) / step) * step)


@router.get("/stats")
def stats(
    db: DB,
    clock: AppClock,
    _admin: Admin,
    day: date | None = None,
    interval: Annotated[int, Query(ge=1, le=240)] = 30,
    session: uuid.UUID | None = None,
) -> StatsOut:
    """Totals, and for one Nigerian day (today unless `day`): check-ins per `interval`
    minutes, how fast the server answered, and daily counters for the 14 days up to it.
    With `session`, the check-ins are that class's arrival, counted from when it started."""
    now = clock.now()
    day = day or now.astimezone(report.WAT).date()
    start, end = report.wat_day_bounds(day)
    if session is not None:
        arrivals = report.session_arrivals(db, session, now=now, minutes=interval)
    else:
        arrivals = report.checkins_over_time(
            db, start=start, end=_end_of_data(start, end, now, interval), minutes=interval
        )
    counters = report.counters(db, first=day - timedelta(days=COUNTER_DAYS - 1), last=day)
    return StatsOut(
        generated_at=now,
        day=day,
        interval_minutes=interval,
        overview=[StatOut(label=k, value=v) for k, v in report.overview(db, now)],
        checkins=[BucketOut(start=b.start, total=b.total, offline=b.offline) for b in arrivals],
        routes=[
            RouteTimingOut(route=r.route, **vars(r.timing))
            for r in report.response_times_by_route(db, start=start, end=end)
        ],
        timings=[
            TimingBucketOut(start=t.start, **vars(t.timing))
            for t in report.response_times_over_time(db, start=start, end=end, minutes=interval)
        ],
        counters={
            name: [CounterOut(day=d, count=c) for d, c in sorted(days.items())]
            for name, days in counters.items()
        },
    )
