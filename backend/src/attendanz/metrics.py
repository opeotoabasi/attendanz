"""Counters and request timings.

Numbers only: never a person, an address or an IP (docs/data-inventory.md, ADR 0034).

- `count_event` adds to a daily counter inside the caller's transaction, so the count is
  exactly as true as the thing it counts.
- `RequestTimings` keeps request durations in memory and saves them every few seconds, one
  row per minute, route and kind of answer. A crash can lose the last few seconds.
- `/health` is never timed and neither is a request that matched no route. Both come from
  pings and scanners, and writing for them would keep the (free) database awake all day.
"""

import logging
import threading
import time
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Protocol

from sqlalchemy import delete, func
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import Session, sessionmaker
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from attendanz.clock import Clock
from attendanz.limits import stamp_arrival
from attendanz.models import DailyCounter, RequestStat

log = logging.getLogger(__name__)

# Upper edges of the timing buckets, in milliseconds. The last bucket is "longer".
BUCKET_EDGES_MS = (50, 100, 250, 500, 1000)
_MAX_CELLS = 5000  # buffered (minute, route, kind) groups; more are dropped, never stored
_PRUNE_EVERY_SECONDS = 6 * 3600
UNTIMED_ROUTES = frozenset({"/health"})


class Event:
    """Names of daily counters. Rejections are `checkin_rejected_` plus the reason."""

    SELFIE_DELETED_REVIEWED = "selfie_deleted_reviewed"
    SELFIE_DELETED_EXPIRED = "selfie_deleted_expired"
    CHECKIN_METADATA_CLEARED = "checkin_metadata_cleared"
    JOIN_REQUEST_DELETED = "join_request_deleted"
    DEMO_CLASS_DELETED = "demo_class_deleted"
    CHECKIN_REJECTED_PREFIX = "checkin_rejected_"


def count_event(db: Session, name: str, n: int = 1, *, now: datetime) -> None:
    """Add `n` to today's counter `name` (days are UTC). Part of the caller's transaction:
    the caller commits."""
    if n <= 0:
        return
    insert = pg_insert(DailyCounter).values(day=now.astimezone(UTC).date(), name=name, count=n)
    db.execute(
        insert.on_conflict_do_update(
            index_elements=[DailyCounter.day, DailyCounter.name],
            set_={"count": DailyCounter.count + n},
        )
    )


def bucket_index(ms: int) -> int:
    for index, edge in enumerate(BUCKET_EDGES_MS):
        if ms <= edge:
            return index
    return len(BUCKET_EDGES_MS)


@dataclass
class _Cell:
    count: int = 0
    total_ms: int = 0
    max_ms: int = 0
    buckets: list[int] = field(default_factory=lambda: [0] * (len(BUCKET_EDGES_MS) + 1))

    def add(self, ms: int) -> None:
        self.count += 1
        self.total_ms += ms
        self.max_ms = max(self.max_ms, ms)
        self.buckets[bucket_index(ms)] += 1

    def absorb(self, other: "_Cell") -> None:
        self.count += other.count
        self.total_ms += other.total_ms
        self.max_ms = max(self.max_ms, other.max_ms)
        for i, n in enumerate(other.buckets):
            self.buckets[i] += n


_Key = tuple[datetime, str, str]


class RequestTimings:
    def __init__(
        self,
        session_factory: "sessionmaker[Session]",
        *,
        flush_seconds: int,
        keep_days: int,
    ) -> None:
        self._session_factory = session_factory
        self._flush_seconds = flush_seconds
        self._keep_days = keep_days
        self._cells: dict[_Key, _Cell] = {}
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._last_prune = time.monotonic()

    def record(self, route: str, status: int, ms: float, now: datetime) -> None:
        minute = now.astimezone(UTC).replace(second=0, microsecond=0)
        key = (minute, route[:120], f"{status // 100}xx")
        with self._lock:
            cell = self._cells.get(key)
            if cell is None:
                if len(self._cells) >= _MAX_CELLS:
                    return
                cell = self._cells[key] = _Cell()
            cell.add(round(ms))

    def flush(self) -> int:
        """Save what is buffered. Returns how many rows were written (0 if the database could
        not be reached: the timings are kept for the next try)."""
        with self._lock:
            cells, self._cells = self._cells, {}
        if not cells:
            return 0
        try:
            with self._session_factory() as db:
                for (minute, route, status_class), c in cells.items():
                    row = pg_insert(RequestStat).values(
                        minute=minute,
                        route=route,
                        status_class=status_class,
                        count=c.count,
                        total_ms=c.total_ms,
                        max_ms=c.max_ms,
                        le_50=c.buckets[0],
                        le_100=c.buckets[1],
                        le_250=c.buckets[2],
                        le_500=c.buckets[3],
                        le_1000=c.buckets[4],
                        over_1000=c.buckets[5],
                    )
                    db.execute(
                        row.on_conflict_do_update(
                            index_elements=[
                                RequestStat.minute,
                                RequestStat.route,
                                RequestStat.status_class,
                            ],
                            set_={
                                "count": RequestStat.count + row.excluded.count,
                                "total_ms": RequestStat.total_ms + row.excluded.total_ms,
                                "max_ms": func.greatest(RequestStat.max_ms, row.excluded.max_ms),
                                "le_50": RequestStat.le_50 + row.excluded.le_50,
                                "le_100": RequestStat.le_100 + row.excluded.le_100,
                                "le_250": RequestStat.le_250 + row.excluded.le_250,
                                "le_500": RequestStat.le_500 + row.excluded.le_500,
                                "le_1000": RequestStat.le_1000 + row.excluded.le_1000,
                                "over_1000": RequestStat.over_1000 + row.excluded.over_1000,
                            },
                        )
                    )
                if time.monotonic() - self._last_prune > _PRUNE_EVERY_SECONDS:
                    prune_request_stats(db, datetime.now(UTC), self._keep_days)
                    self._last_prune = time.monotonic()
                db.commit()
        except SQLAlchemyError:
            log.warning("could not save request timings; will try again", exc_info=False)
            self._put_back(cells)
            return 0
        return len(cells)

    def _put_back(self, cells: dict[_Key, _Cell]) -> None:
        with self._lock:
            for key, cell in cells.items():
                mine = self._cells.get(key)
                if mine is not None:
                    mine.absorb(cell)
                elif len(self._cells) < _MAX_CELLS:
                    self._cells[key] = cell

    def start(self) -> None:
        """Save every `flush_seconds` in the background (nothing runs when it is 0)."""
        if self._flush_seconds <= 0 or self._thread is not None:
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, name="request-timings", daemon=True)
        self._thread.start()

    def _run(self) -> None:
        while not self._stop.wait(self._flush_seconds):
            self.flush()

    def stop(self) -> None:
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=5)
            self._thread = None
        self.flush()


def prune_request_stats(db: Session, now: datetime, keep_days: int) -> int:
    """Delete per-minute timings older than `keep_days`. Caller commits."""
    result = db.execute(
        delete(RequestStat).where(RequestStat.minute < now - timedelta(days=keep_days))
    )
    return int(result.rowcount)  # type: ignore[attr-defined]


class TimingSink(Protocol):
    def record(self, route: str, status: int, ms: float, now: datetime) -> None: ...


class TimingMiddleware:
    """Times every request that matched a route and hands it to `RequestTimings`."""

    def __init__(self, app: ASGIApp, timings: TimingSink, clock: Clock) -> None:
        self.app = app
        self._timings = timings
        self._clock = clock

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        stamp_arrival(scope)  # before any waiting in line (ADR 0036)
        started = time.perf_counter()
        status = 500

        async def send_and_note(message: Message) -> None:
            nonlocal status
            if message["type"] == "http.response.start":
                status = int(message["status"])
            await send(message)

        try:
            await self.app(scope, receive, send_and_note)
        finally:
            # Routing fills in the route's pattern; a request that matched none has no route.
            pattern = getattr(scope.get("route"), "path", None)
            if pattern and pattern not in UNTIMED_ROUTES:
                self._timings.record(
                    f"{scope['method']} {pattern}",
                    status,
                    (time.perf_counter() - started) * 1000,
                    self._clock.now(),
                )
