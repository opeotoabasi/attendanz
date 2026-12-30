"""Admission control: only so many requests are worked on at once; the rest wait their turn.

Why (ADR 0036): a request takes a database connection at its first query and keeps it until it
finishes, but it passes through several worker threads on the way (the sign-in check, the
endpoint, closing the session). Under a burst (a whole class tapping in together) every worker
ends up waiting for a connection, while the requests that hold the connections wait for a worker.
Neither side can move, and after the pool's 30 s timeout the requests fail. Waiting here, in
the event loop, costs no thread and no connection, so a request that is let in always finds
both.
"""

import asyncio
import time

from starlette.requests import Request
from starlette.types import ASGIApp, Receive, Scope, Send

# Never queued: the keep-awake ping must answer even when the app is busy, and it uses no database.
UNLIMITED_PATHS = frozenset({"/health"})


class ConcurrencyLimit:
    """A pure ASGI middleware, so streaming and cancellation behave as without it."""

    def __init__(self, app: ASGIApp, limit: int) -> None:
        if limit < 1:
            raise ValueError("limit must be at least 1")
        self.app = app
        self._limit = limit
        # Created on first use, inside the running event loop.
        self._gate: asyncio.Semaphore | None = None

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http" or scope["path"] in UNLIMITED_PATHS:
            await self.app(scope, receive, send)
            return
        if self._gate is None:
            self._gate = asyncio.Semaphore(self._limit)
        async with self._gate:
            await self.app(scope, receive, send)


# --- When the request arrived ---------------------------------------------------------------
# A token is judged at the moment the request reached the server, not when a worker finally got
# to it: time spent waiting in line is the server's, not the student's. The timing middleware,
# the outermost one, stamps the arrival; the check-in endpoint asks how long ago that was.
ARRIVED = "arrived_at"
# A safety cap: no request is ever credited more than this, whatever the stamp says.
MAX_QUEUE_CREDIT_SECONDS = 60.0


def stamp_arrival(scope: Scope) -> None:
    scope.setdefault("state", {}).setdefault(ARRIVED, time.perf_counter())


def waited_seconds(request: Request) -> float:
    """Seconds since the request reached the server, at most MAX_QUEUE_CREDIT_SECONDS."""
    arrived = request.scope.get("state", {}).get(ARRIVED)
    if arrived is None:
        return 0.0
    return float(min(max(time.perf_counter() - arrived, 0.0), MAX_QUEUE_CREDIT_SECONDS))
