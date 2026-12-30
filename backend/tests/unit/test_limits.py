"""The admission gate: at most N requests inside at once, /health never waits."""

import asyncio

import pytest
from starlette.types import Message, Receive, Scope, Send

from attendanz.limits import ConcurrencyLimit


class Slow:
    """An app that holds each request for a moment and records how many were inside at once."""

    def __init__(self) -> None:
        self.inside = 0
        self.most = 0
        self.done = 0

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        self.inside += 1
        self.most = max(self.most, self.inside)
        await asyncio.sleep(0.01)
        self.inside -= 1
        self.done += 1


async def _call(app: ConcurrencyLimit, path: str, kind: str = "http") -> None:
    async def receive() -> Message:
        return {"type": "http.request"}

    async def send(message: Message) -> None:
        return None

    await app({"type": kind, "path": path}, receive, send)


async def _all(app: ConcurrencyLimit, path: str, n: int, kind: str = "http") -> None:
    await asyncio.gather(*(_call(app, path, kind) for _ in range(n)))


def test_only_the_limit_is_let_in_at_once() -> None:
    inner = Slow()
    gate = ConcurrencyLimit(inner, limit=3)
    asyncio.run(_all(gate, "/checkins", 20))
    assert inner.most == 3
    assert inner.done == 20  # everyone is served in the end


def test_health_is_never_queued() -> None:
    inner = Slow()
    gate = ConcurrencyLimit(inner, limit=1)
    asyncio.run(_all(gate, "/health", 10))
    assert inner.most == 10


def test_other_scope_types_pass_straight_through() -> None:
    inner = Slow()
    gate = ConcurrencyLimit(inner, limit=1)
    asyncio.run(_all(gate, "/ws", 5, kind="lifespan"))
    assert inner.most == 5


def test_a_failing_request_gives_its_place_back() -> None:
    class Boom:
        async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
            raise RuntimeError("boom")

    gate = ConcurrencyLimit(Boom(), limit=1)
    for _ in range(3):
        with pytest.raises(RuntimeError):
            asyncio.run(_call(gate, "/x"))


def test_the_limit_must_be_positive() -> None:
    with pytest.raises(ValueError):
        ConcurrencyLimit(Slow(), limit=0)
