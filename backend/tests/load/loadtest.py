"""A burst of check-ins against a running server, to see how it copes with a class arriving.

Run the server on its own empty database, with the CPU and memory limits of the real host
(see docs/load-test.md), then:

    uv run python -m tests.load.loadtest --base http://127.0.0.1:8123 --mail-log server.log

It signs in a rep and N students through the real endpoints (the server's console mailer
writes each code to `--mail-log`), binds a made-up phone to each student, then for each round
starts a session and has every student read the open classes and check in, all at once (or
spread over `--spread` seconds). It prints how long each kind of request took and how the
check-ins came out. It never touches a real database: give it the load-test one only.
"""

import argparse
import asyncio
import base64
import contextlib
import random
import re
import statistics
import time
import uuid
from collections import Counter
from dataclasses import dataclass, field
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import httpx2 as httpx
from sqlalchemy import create_engine
from sqlalchemy.orm import Session

from attendanz import rep_codes
from attendanz.config import get_settings
from attendanz.crypto.token import window_at
from tests.phone import FakePhone

REP_EMAIL = "rep.csc2021001@student.oauife.edu.ng"
SIGN_IN_PARALLEL = 8


@dataclass
class Student:
    email: str
    phone: FakePhone = field(default_factory=FakePhone)
    headers: dict[str, str] = field(default_factory=dict)


@dataclass(frozen=True)
class Live:
    id: uuid.UUID
    secret: bytes
    short_id: int


@dataclass(frozen=True)
class Timed:
    kind: str
    ms: float
    outcome: str


def read_code(log: Path, email: str) -> str | None:
    found = re.findall(
        rf"sign-in code for {re.escape(email)}: (\d+)", log.read_text("utf-8", "replace")
    )
    return found[-1] if found else None


async def sign_in(client: httpx.AsyncClient, log: Path, email: str) -> dict[str, str]:
    r = await client.post("/auth/request-code", json={"email": email})
    assert r.status_code == 202, r.text
    code = None
    for _ in range(200):  # the mailer writes it a moment after the reply
        code = read_code(log, email)
        if code:
            break
        await asyncio.sleep(0.1)
    assert code, f"no code for {email} in {log}"
    r = await client.post("/auth/verify-code", json={"email": email, "code": code, "consent": True})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['access_token']}"}


async def set_up(
    client: httpx.AsyncClient, log: Path, students: list[Student]
) -> tuple[dict[str, str], str]:
    """The rep, the class, one course, and every student signed in with a phone bound."""
    settings = get_settings()
    rep = await sign_in(client, log, REP_EMAIL)
    dept, year = rep_codes.parse_class("CSC/2021")
    engine = create_engine(str(settings.database_url))
    with Session(engine) as db:
        code = rep_codes.issue(db, settings, datetime.now(UTC), dept, year)
        db.commit()
    engine.dispose()
    r = await client.post("/classes/claim", json={"code": code}, headers=rep)
    assert r.status_code == 200, r.text
    r = await client.post(
        f"/classes/{r.json()['id']}/courses",
        json={"code": "csc401", "title": "Load test"},
        headers=rep,
    )
    assert r.status_code == 201, r.text
    course_id = str(r.json()["id"])

    gate = asyncio.Semaphore(SIGN_IN_PARALLEL)

    async def one(student: Student) -> None:
        async with gate:
            student.headers = await sign_in(client, log, student.email)
            r = await client.post(
                "/devices",
                json={"public_key": student.phone.public_key_b64},
                headers=student.headers,
            )
            assert r.status_code == 201, r.text
            student.phone.device_id = uuid.UUID(r.json()["device_id"])

    await asyncio.gather(*(one(s) for s in students))
    return rep, course_id


async def start_session(client: httpx.AsyncClient, rep: dict[str, str], course_id: str) -> Live:
    r = await client.post("/sessions", json={"course_id": course_id, "tier": "open"}, headers=rep)
    assert r.status_code == 201, r.text
    body = r.json()
    return Live(
        uuid.UUID(body["session_id"]), base64.b64decode(body["secret"]), int(body["short_id"], 16)
    )


async def timed(
    client: httpx.AsyncClient, kind: str, method: str, url: str, **kwargs: Any
) -> tuple[Timed, httpx.Response | None]:
    t0 = time.perf_counter()
    try:
        r = await client.request(method, url, **kwargs)
    except httpx.HTTPError as e:
        return Timed(kind, (time.perf_counter() - t0) * 1000, f"error {type(e).__name__}"), None
    ms = (time.perf_counter() - t0) * 1000
    return Timed(kind, ms, "ok" if r.status_code == 200 else f"http {r.status_code}"), r


async def arrive(
    client: httpx.AsyncClient, student: Student, item: dict[str, Any], delay: float, reads: bool
) -> list[Timed]:
    """One student: open the app (read the open classes), then check in."""
    if delay:
        await asyncio.sleep(delay)
    out: list[Timed] = []
    if reads:
        t, _ = await timed(
            client, "GET /sessions/active", "GET", "/sessions/active", headers=student.headers
        )
        out.append(t)
    t, r = await timed(
        client,
        "POST /checkins",
        "POST",
        "/checkins",
        json={"checkins": [item]},
        headers=student.headers,
    )
    if r is not None and r.status_code == 200:
        t = Timed(t.kind, t.ms, str(r.json()["results"][0]["status"]))
    out.append(t)
    return out


async def rep_watches(
    client: httpx.AsyncClient, rep: dict[str, str], session: Live, stop: asyncio.Event
) -> list[Timed]:
    """The rep's live screen asks for the arrivals every three seconds."""
    out: list[Timed] = []
    while not stop.is_set():
        t, _ = await timed(
            client,
            "GET /sessions/{id}/checkins (rep)",
            "GET",
            f"/sessions/{session.id}/checkins",
            headers=rep,
        )
        out.append(t)
        with contextlib.suppress(TimeoutError):
            await asyncio.wait_for(stop.wait(), 3)
    return out


def pct(values: list[float], p: int) -> float:
    return (
        statistics.quantiles(values, n=100, method="inclusive")[p - 1]
        if len(values) > 1
        else values[0]
    )


def report(label: str, results: list[Timed], wall: float) -> None:
    print(f"\n{label}: {wall:.1f} s from the first request to the last answer")
    for kind in sorted({r.kind for r in results}):
        mine = [r for r in results if r.kind == kind]
        ms = [r.ms for r in mine]
        outcomes = Counter(r.outcome for r in mine)
        print(
            f"  {kind:<40} {len(mine):>4} sent   median {statistics.median(ms):>6.0f} ms   "
            f"95% within {pct(ms, 95):>6.0f} ms   slowest {max(ms):>6.0f} ms   {dict(outcomes)}"
        )


async def run(args: argparse.Namespace) -> None:
    log = Path(args.mail_log)
    students = [
        Student(f"s{i}.csc2021{i:03d}@student.oauife.edu.ng") for i in range(2, args.students + 2)
    ]
    limits = httpx.Limits(
        max_connections=args.students + 10, max_keepalive_connections=args.students + 10
    )
    async with httpx.AsyncClient(base_url=args.base, timeout=90, limits=limits) as client:
        t0 = time.perf_counter()
        rep, course_id = await set_up(client, log, students)
        took = time.perf_counter() - t0
        print(f"set-up: {args.students} students signed in and phones bound in {took:.0f} s")
        rng = random.Random(7)  # noqa: S311  (arrival times, not a secret)
        for n in range(1, args.rounds + 1):
            session = await start_session(client, rep, course_id)
            window = window_at(datetime.now(UTC))
            items = [
                s.phone.checkin(session=session, window=window) for s in students
            ]  # signed before the clock starts
            delays = (
                [rng.uniform(0, args.spread) for _ in students]
                if args.spread
                else [0.0] * len(students)
            )
            stop = asyncio.Event()
            watcher = asyncio.create_task(rep_watches(client, rep, session, stop))
            t0 = time.perf_counter()
            batches = await asyncio.gather(
                *(
                    arrive(client, s, i, d, not args.no_reads)
                    for s, i, d in zip(students, items, delays, strict=True)
                )
            )
            wall = time.perf_counter() - t0
            stop.set()
            results = [t for batch in batches for t in batch] + await watcher
            how = f"spread over {args.spread:.0f} s" if args.spread else "all at once"
            report(f"round {n}: {args.students} students, {how}", results, wall)
            await client.post(f"/sessions/{session.id}/end", headers=rep)


def main() -> None:
    p = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    p.add_argument("--base", required=True, help="the server, e.g. http://127.0.0.1:8123")
    p.add_argument("--mail-log", required=True, help="the file the server's stdout goes to")
    p.add_argument("--students", type=int, default=100)
    p.add_argument("--rounds", type=int, default=3)
    p.add_argument(
        "--spread", type=float, default=0, help="seconds to spread arrivals over; 0 is all at once"
    )
    p.add_argument(
        "--no-reads",
        action="store_true",
        help="skip the read each student makes before checking in",
    )
    asyncio.run(run(p.parse_args()))


if __name__ == "__main__":
    main()
