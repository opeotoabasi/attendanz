"""Timed sessions, keeping one open longer, and telling the class it is open (ADR 0022)."""

from typing import Any

from attendanz.crypto.token import window_at
from tests.integration.conftest import (
    OUTSIDER,
    REP,
    STUDENT,
    STUDENT2,
    Api,
    Course,
    LiveSession,
)
from tests.integration.test_checkins import flags_of
from tests.phone import FakePhone

ADA_PHONE, TUNDE_PHONE, REP_PHONE = ("a" * 40, "t" * 40, "r" * 40)


def _start(api: Api, course: Course, **body: Any) -> Any:
    return api.client.post("/sessions", json={"course_id": course.id, **body}, headers=course.rep)


def _seconds_open(api: Api, body: dict[str, Any]) -> float:
    from datetime import datetime

    until = datetime.fromisoformat(body["expires_at"])
    return (until - api.clock.now()).total_seconds()


def _live(body: dict[str, Any]) -> LiveSession:
    import base64
    import uuid

    return LiveSession(
        id=uuid.UUID(body["session_id"]),
        secret=base64.b64decode(body["secret"]),
        short_id=int(body["short_id"], 16),
        body=body,
    )


def test_a_session_closes_after_its_minutes(api: Api, course: Course) -> None:
    r = _start(api, course, minutes=5)
    assert r.status_code == 201, r.text
    assert _seconds_open(api, r.json()) == 300
    session = _live(r.json())
    ada, phone = api.sign_in(STUDENT), FakePhone()
    api.bind(ada, phone)
    api.clock.advance(seconds=290)
    item = phone.checkin(session=session, window=window_at(api.clock.now()))
    assert api.checkin(ada, item)[0]["status"] == "accepted"

    # A minute after it closed: not refused, but a person looks at it.
    late, other = api.sign_in(STUDENT2), FakePhone()
    api.bind(late, other)
    api.clock.advance(seconds=70)
    item = other.checkin(session=session, window=window_at(api.clock.now()))
    [res] = api.checkin(late, item)
    assert res["status"] == "pending_review"
    assert "window_outside_session" in flags_of(api, res)
    # Nothing is running, so another can be started.
    assert _start(api, course, minutes=5).status_code == 201


def test_without_minutes_it_stays_open_as_before(api: Api, course: Course) -> None:
    assert _seconds_open(api, _start(api, course).json()) == 4 * 3600


def test_minutes_have_limits(api: Api, course: Course) -> None:
    for bad in (0, -5, 241):
        assert _start(api, course, minutes=bad).status_code == 422


def test_a_live_session_can_be_kept_open_longer(api: Api, course: Course) -> None:
    body = _start(api, course, minutes=5).json()
    url = f"/sessions/{body['session_id']}/extend"
    api.clock.advance(seconds=120)
    r = api.client.post(url, json={"minutes": 5}, headers=course.assistant)
    assert r.status_code == 200, r.text
    assert _seconds_open(api, r.json()) == 180 + 300
    for _ in range(5):
        r = api.client.post(url, json={"minutes": 60}, headers=course.rep)
    assert _seconds_open(api, r.json()) == 4 * 3600  # never past the longest allowed

    assert (
        api.client.post(url, json={"minutes": 5}, headers=api.sign_in(STUDENT)).status_code == 403
    )
    api.client.post(f"/sessions/{body['session_id']}/end", headers=course.rep)
    assert api.client.post(url, json={"minutes": 5}, headers=course.rep).status_code == 409


def _ask(api: Api, headers: dict[str, str], token: str) -> None:
    r = api.client.put("/me/push-token", json={"token": token}, headers=headers)
    assert r.status_code == 204, r.text


def test_the_class_is_told_when_a_session_opens(api: Api, course: Course) -> None:
    _ask(api, api.sign_in(STUDENT), ADA_PHONE)
    _ask(api, api.sign_in(OUTSIDER), "o" * 40)  # not on this course
    _ask(api, course.rep, REP_PHONE)  # started it: knows already
    body = _start(api, course, minutes=5).json()
    [(tokens, notice)] = api.notifier.sent
    assert tokens == [ADA_PHONE]  # STUDENT2 takes the course but never asked
    assert notice.data() == {
        "type": "session_open",
        "session_id": body["session_id"],
        "course_code": "CSC401",
        "course_title": "Compilers",
        "closes_at_ms": str(int((api.clock.now().timestamp() + 300) * 1000)),
    }
    assert notice.ttl_seconds == 300


def test_phones_that_left_are_forgotten_and_a_phone_has_one_owner(api: Api, course: Course) -> None:
    ada, tunde = api.sign_in(STUDENT), api.sign_in(STUDENT2)
    _ask(api, ada, ADA_PHONE)
    _ask(api, tunde, ADA_PHONE)  # the phone changed hands
    _ask(api, ada, TUNDE_PHONE)
    _ask(api, ada, "n" * 40)  # a new token replaces the old one
    api.notifier.gone = {ADA_PHONE}
    first = _start(api, course).json()
    assert api.notifier.sent[0][0] == [ADA_PHONE, "n" * 40]
    api.client.post(f"/sessions/{first['session_id']}/end", headers=course.rep)
    assert api.client.delete("/me/push-token", headers=ada).status_code == 204
    _start(api, course)
    assert len(api.notifier.sent) == 1  # nobody left to tell
    assert api.sign_in(REP)
