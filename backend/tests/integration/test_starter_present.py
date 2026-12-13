"""Whoever starts a class is present at it (ADR 0023)."""

from datetime import datetime
from typing import Any

from tests.integration.conftest import REP, STUDENT, Api, Course
from tests.integration.test_prepared import prepared
from tests.integration.test_timetable import _setup


def _start(api: Api, course: Course, headers: dict[str, str], **body: Any) -> Any:
    r = api.client.post("/sessions", json={"course_id": course.id, **body}, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


def _checkins(api: Api, course: Course, session_id: str) -> Any:
    return api.client.get(f"/sessions/{session_id}/checkins", headers=course.rep).json()


def test_the_rep_who_starts_is_present_and_says_why(api: Api, course: Course) -> None:
    started = _start(api, course, course.rep, tier="test", minutes=5)
    [row] = _checkins(api, course, started["session_id"])
    assert (row["status"], row["flags"], row["signals"]) == (
        "accepted",
        ["started_the_session"],
        [],
    )
    live = api.client.get(f"/sessions/{started['session_id']}/arrivals", headers=course.rep).json()
    assert live["checked_in"] == 1
    assert api.client.get("/reviews", headers=course.rep).json() == []
    [mine] = [
        s
        for s in api.client.get("/sessions/active", headers=course.rep).json()
        if s["session_id"] == started["session_id"]
    ]
    assert mine["my_status"] == "accepted"
    assert mine["my_checkin_at"] is not None
    [me] = [
        c
        for c in api.client.get("/me/attendance", headers=course.rep).json()
        if c["course_id"] == course.id
    ]
    assert (me["held"], me["present"]) == (1, 1)


def test_only_the_one_who_starts(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    started = _start(api, course, course.assistant)
    assert len(_checkins(api, course, started["session_id"])) == 1
    for other in (course.rep, ada):
        [s] = api.client.get("/sessions/active", headers=other).json()
        assert s["my_status"] is None
    # Asking again with the session open does not add another.
    again = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert again.status_code == 409
    assert len(_checkins(api, course, started["session_id"])) == 1


def test_a_start_with_no_internet_counts_once_reported(api: Api, course: Course) -> None:
    _setup(api, course)
    [row] = prepared(api, course.rep)
    url = f"/sessions/{row['session_id']}"
    assert _checkins(api, course, row["session_id"]) == []  # made ahead: nobody is there yet
    began = api.clock.now()
    api.clock.advance(seconds=300)
    for _ in range(2):  # a report sent twice is one attendance
        r = api.client.post(
            f"{url}/report", json={"started_at": began.isoformat()}, headers=course.rep
        )
        assert r.status_code == 200, r.text
    [mine] = _checkins(api, course, row["session_id"])
    assert (mine["email"], mine["status"]) == (REP, "accepted")
    assert datetime.fromisoformat(mine["received_at"]) == began


def test_an_end_that_arrives_before_the_report_counts_too(api: Api, course: Course) -> None:
    _setup(api, course)
    [row] = prepared(api, course.assistant)
    r = api.client.post(f"/sessions/{row['session_id']}/end", headers=course.rep)
    assert r.status_code == 200, r.text
    [mine] = _checkins(api, course, row["session_id"])
    assert mine["email"] == REP  # who ran it, not whose phone asked for it to be made
