"""Sessions made ahead for planned lectures, so a rep's phone can start one offline (ADR 0018).

The test clock is Thursday 2026-12-03, 10:00:05 Nigerian time; the planned lecture is Thursday
10:00 to 12:00.
"""

import base64
import uuid
from typing import Any

import pytest

from attendanz.crypto.token import window_at
from tests.integration.conftest import ASSISTANT, STUDENT, Api, Course, LiveSession
from tests.integration.test_checkins import flags_of
from tests.integration.test_timetable import THURSDAY_10_12, _lectures, _setup
from tests.phone import FakePhone

LATER = {"weekday": 4, "start": "14:00", "end": "16:00", "venue": "LT2"}


def prepared(api: Api, headers: dict[str, str]) -> list[dict[str, Any]]:
    r = api.client.get("/sessions/prepared", headers=headers)
    assert r.status_code == 200, r.text
    rows: list[dict[str, Any]] = r.json()
    return rows


def as_session(row: dict[str, Any]) -> LiveSession:
    return LiveSession(
        id=uuid.UUID(row["session_id"]),
        secret=base64.b64decode(row["secret"]),
        short_id=int(row["short_id"], 16),
        body=row,
    )


def ids(api: Api, path: str, headers: dict[str, str]) -> list[str]:
    r = api.client.get(path, headers=headers)
    assert r.status_code == 200, r.text
    return [s["session_id"] for s in r.json()]


@pytest.fixture
def planned(api: Api, course: Course) -> Course:
    _setup(api, course)
    return course


def test_a_rep_gets_the_sessions_of_lectures_in_the_next_24_hours(
    api: Api, planned: Course
) -> None:
    [row] = prepared(api, planned.assistant)
    assert (row["course_code"], row["tier"], row["venue"]) == ("CSC401", "lecture", "LT 1")
    assert row["lecture_starts_at"] == "2026-12-03T09:00:00Z"
    assert row["lecture_ends_at"] == "2026-12-03T11:00:00Z"
    assert len(base64.b64decode(row["secret"])) == 32
    assert row["max_session_seconds"] == 4 * 3600
    # The same session every time, on any phone of the class.
    assert prepared(api, planned.rep) == [
        {**row, "server_time_ms": prepared(api, planned.rep)[0]["server_time_ms"]}
    ]


def test_students_get_nothing_and_do_not_see_it_as_a_running_session(
    api: Api, planned: Course
) -> None:
    [row] = prepared(api, planned.rep)
    student = api.sign_in(STUDENT)
    assert prepared(api, student) == []
    assert ids(api, "/sessions/running", planned.rep) == []
    # Inside its window students can check in to it, so they are told it exists.
    assert ids(api, "/sessions/active", student) == [row["session_id"]]


def test_a_lecture_later_today_is_not_open_yet(api: Api, course: Course) -> None:
    _setup(api, course, LATER)
    [row] = prepared(api, course.rep)
    student = api.sign_in(STUDENT)
    assert ids(api, "/sessions/active", student) == []
    # And it does not stop an unscheduled session being started meanwhile.
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert r.status_code == 201, r.text
    assert r.json()["session_id"] != row["session_id"]


def test_nothing_is_prepared_beyond_24_hours_or_for_cancelled_lectures(
    api: Api, planned: Course
) -> None:
    [row] = prepared(api, planned.rep)
    assert row["lecture_starts_at"].startswith("2026-12-03")  # not the 10th
    lecture = _lectures(api, planned.rep)[0]
    r = api.client.post(f"/lectures/{lecture['id']}/cancel", headers=planned.rep)
    assert r.status_code == 200
    assert prepared(api, planned.rep) == []


def test_starting_the_lecture_online_uses_the_prepared_session(api: Api, planned: Course) -> None:
    [row] = prepared(api, planned.rep)
    lecture = _lectures(api, planned.rep)[0]
    r = api.client.post(
        "/sessions",
        json={"course_id": planned.id, "lecture_id": lecture["id"], "tier": "test"},
        headers=planned.assistant,
    )
    assert r.status_code == 201, r.text
    started = r.json()
    assert (started["session_id"], started["short_id"], started["secret"]) == (
        row["session_id"],
        row["short_id"],
        row["secret"],
    )
    assert started["tier"] == "test"
    assert ids(api, "/sessions/running", planned.rep) == [row["session_id"]]
    assert prepared(api, planned.rep) == []  # started: phones use the live session


def test_a_check_in_to_a_session_started_offline_is_accepted(api: Api, planned: Course) -> None:
    [row] = prepared(api, planned.rep)
    session = as_session(row)
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    [res] = api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    assert (res["status"], res["score"]) == ("accepted", 100)
    assert flags_of(api, res) == []


def test_reporting_an_offline_start_makes_it_a_started_session(api: Api, planned: Course) -> None:
    [row] = prepared(api, planned.rep)
    started = api.clock.now()
    api.clock.advance(seconds=600)
    r = api.client.post(
        f"/sessions/{row['session_id']}/report",
        json={"started_at": started.isoformat()},
        headers=planned.assistant,
    )
    assert r.status_code == 200, r.text
    assert ids(api, "/sessions/running", planned.rep) == [row["session_id"]]
    assert prepared(api, planned.rep) == []

    ended = api.clock.now()
    r = api.client.post(
        f"/sessions/{row['session_id']}/report",
        json={"started_at": started.isoformat(), "ended_at": ended.isoformat()},
        headers=planned.assistant,
    )
    assert r.status_code == 200, r.text
    assert r.json()["ended_at"] is not None
    assert ids(api, "/sessions/running", planned.rep) == []


def test_only_a_runner_can_report(api: Api, planned: Course) -> None:
    [row] = prepared(api, planned.rep)
    body = {"started_at": api.clock.now().isoformat()}
    r = api.client.post(
        f"/sessions/{row['session_id']}/report", json=body, headers=api.sign_in(STUDENT)
    )
    assert r.status_code == 403


def test_cancelling_after_a_phone_started_it_flags_the_check_in(api: Api, planned: Course) -> None:
    [row] = prepared(api, planned.rep)
    session = as_session(row)
    lecture = _lectures(api, planned.rep)[0]
    assert (
        api.client.post(f"/lectures/{lecture['id']}/cancel", headers=planned.rep).status_code == 200
    )
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    [res] = api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    assert res["status"] == "pending_review"  # never lost, never hard-rejected
    assert flags_of(api, res) == ["lecture_cancelled"]
    # The phone's report is refused: the session was replaced.
    r = api.client.post(
        f"/sessions/{row['session_id']}/report",
        json={"started_at": api.clock.now().isoformat()},
        headers=planned.rep,
    )
    assert r.status_code == 409


def test_changing_the_timetable_replaces_the_session(api: Api, planned: Course) -> None:
    [old] = prepared(api, planned.rep)
    [slot] = [s for s in api.client.get(f"/courses/{planned.id}/slots", headers=planned.rep).json()]
    r = api.client.patch(
        f"/slots/{slot['id']}", json={**THURSDAY_10_12, "start": "11:00"}, headers=planned.rep
    )
    assert r.status_code == 200, r.text
    [new] = prepared(api, planned.rep)
    assert new["session_id"] != old["session_id"]
    assert new["secret"] != old["secret"]
    assert new["lecture_starts_at"] == "2026-12-03T10:00:00Z"


def test_removing_an_assistant_gives_the_class_new_secrets(api: Api, planned: Course) -> None:
    [old] = prepared(api, planned.rep)
    rows = api.client.get(f"/classes/{planned.class_id}/members", headers=planned.rep).json()
    removed = next(m["user_id"] for m in rows if m["email"] == ASSISTANT)
    r = api.client.delete(f"/classes/{planned.class_id}/assistants/{removed}", headers=planned.rep)
    assert r.status_code == 204, r.text
    [new] = prepared(api, planned.rep)
    assert new["session_id"] != old["session_id"]
    assert new["secret"] != old["secret"]
    assert prepared(api, planned.assistant) == []  # no longer runs the class


def test_a_started_lecture_keeps_its_session_when_the_timetable_changes(
    api: Api, planned: Course
) -> None:
    lecture = _lectures(api, planned.rep)[0]
    r = api.client.post(
        "/sessions",
        json={"course_id": planned.id, "lecture_id": lecture["id"]},
        headers=planned.rep,
    )
    assert r.status_code == 201
    [slot] = api.client.get(f"/courses/{planned.id}/slots", headers=planned.rep).json()
    api.client.patch(
        f"/slots/{slot['id']}", json={**THURSDAY_10_12, "start": "11:00"}, headers=planned.rep
    )
    assert _lectures(api, planned.rep)[0]["session_id"] == r.json()["session_id"]
