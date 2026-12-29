"""Request timing buckets and the middleware that times requests (ADR 0034)."""

from datetime import datetime

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from attendanz.clock import FixedClock
from attendanz.metrics import TimingMiddleware, bucket_index
from attendanz.report import p95_upper_bound
from tests.conftest import T0


@pytest.mark.parametrize(
    ("ms", "bucket"),
    [
        (0, 0),
        (50, 0),
        (51, 1),
        (100, 1),
        (101, 2),
        (250, 2),
        (251, 3),
        (500, 3),
        (501, 4),
        (1000, 4),
        (1001, 5),
        (60000, 5),
    ],
)
def test_a_timing_falls_in_the_bucket_whose_upper_edge_it_does_not_pass(
    ms: int, bucket: int
) -> None:
    assert bucket_index(ms) == bucket


@pytest.mark.parametrize(
    ("buckets", "expected"),
    [
        ([0, 0, 0, 0, 0, 0], None),  # nothing recorded
        ([100, 0, 0, 0, 0, 0], 50),
        ([95, 5, 0, 0, 0, 0], 50),  # exactly 95 % are within 50 ms
        ([94, 6, 0, 0, 0, 0], 100),  # one short, so the next bucket
        ([10, 10, 10, 10, 10, 50], None),  # the 95th percentile is over a second
        ([0, 0, 0, 0, 100, 0], 1000),
    ],
)
def test_p95_is_the_upper_edge_of_the_bucket_it_falls_in(
    buckets: list[int], expected: int | None
) -> None:
    assert p95_upper_bound(buckets) == expected


class Sink:
    def __init__(self) -> None:
        self.calls: list[tuple[str, int, float, datetime]] = []

    def record(self, route: str, status: int, ms: float, now: datetime) -> None:
        self.calls.append((route, status, ms, now))


@pytest.fixture
def timed() -> tuple[TestClient, Sink]:
    sink = Sink()
    app = FastAPI()

    @app.get("/items/{item_id}")
    def item(item_id: int) -> dict[str, int]:
        return {"id": item_id}

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    @app.get("/boom")
    def boom() -> None:
        raise RuntimeError("broken on purpose")

    app.add_middleware(TimingMiddleware, timings=sink, clock=FixedClock(T0))
    return TestClient(app, raise_server_exceptions=False), sink


def test_a_request_is_recorded_under_its_route_pattern_never_its_real_address(
    timed: tuple[TestClient, Sink],
) -> None:
    client, sink = timed
    assert client.get("/items/12345").status_code == 200
    [(route, status, ms, when)] = sink.calls
    assert (route, status, when) == ("GET /items/{item_id}", 200, T0)
    assert ms >= 0
    assert "12345" not in route


def test_health_is_never_timed_so_a_ping_cannot_keep_the_database_awake(
    timed: tuple[TestClient, Sink],
) -> None:
    client, sink = timed
    assert client.get("/health").status_code == 200
    assert sink.calls == []


def test_a_request_that_matched_no_route_is_not_timed(timed: tuple[TestClient, Sink]) -> None:
    client, sink = timed
    assert client.get("/wp-login.php").status_code == 404
    assert client.get("/items/not-a-number").status_code == 422  # matched, but invalid
    assert [(c[0], c[1]) for c in sink.calls] == [("GET /items/{item_id}", 422)]


def test_a_crash_is_recorded_as_a_500(timed: tuple[TestClient, Sink]) -> None:
    client, sink = timed
    assert client.get("/boom").status_code == 500
    assert [(c[0], c[1]) for c in sink.calls] == [("GET /boom", 500)]
