"""Marking attendance by hand (ADR 0025)."""

from typing import Any

from tests.integration.conftest import ASSISTANT, STUDENT, Api, Course, start_session


def _rows(api: Api, course: Course, session_id: object) -> dict[str, dict[str, Any]]:
    r = api.client.get(f"/sessions/{session_id}/register", headers=course.rep)
    assert r.status_code == 200, r.text
    return {row["email"]: row for row in r.json()}


def _mark(
    api: Api,
    headers: dict[str, str],
    session_id: object,
    user_id: str,
    reason: str = "phone_dead",
    note: str | None = None,
) -> int:
    r = api.client.post(
        f"/sessions/{session_id}/marks",
        json={"user_id": user_id, "reason": reason, "note": note},
        headers=headers,
    )
    return r.status_code


def test_an_assistant_marks_an_absent_student_and_it_says_who_and_why(
    api: Api, course: Course
) -> None:
    session = start_session(api, course, course.rep)
    ada = _rows(api, course, session.id)[STUDENT]
    assert ada["state"] == "absent"
    assert _mark(api, course.assistant, session.id, ada["user_id"]) == 200

    row = _rows(api, course, session.id)[STUDENT]
    assert (row["state"], row["mark_reason"]) == ("present", "phone_dead")
    assert row["flags"] == ["marked_by_hand"]
    assert row["marked_by"]

    mine = api.client.get("/me/attendance", headers=api.sign_in(STUDENT)).json()
    [course_figures] = [c for c in mine if c["course_id"] == course.id]
    assert course_figures["present"] == 1
    assert [m["reason"] for m in course_figures["marked"]] == ["phone_dead"]


def test_nobody_marks_themselves_and_students_mark_nobody(api: Api, course: Course) -> None:
    session = start_session(api, course, course.rep)
    rows = _rows(api, course, session.id)
    me = rows[ASSISTANT]["user_id"]
    assert _mark(api, course.assistant, session.id, me) == 403
    student = api.sign_in(STUDENT)
    assert _mark(api, student, session.id, rows[ASSISTANT]["user_id"]) == 403


def test_other_needs_a_note_and_present_cannot_be_marked_again(api: Api, course: Course) -> None:
    session = start_session(api, course, course.rep)
    ada = _rows(api, course, session.id)[STUDENT]["user_id"]
    assert _mark(api, course.rep, session.id, ada, "other", "  ") == 422
    assert _mark(api, course.rep, session.id, ada, "other", "on duty") == 200
    assert _mark(api, course.rep, session.id, ada) == 409


def test_a_mark_can_be_undone(api: Api, course: Course) -> None:
    session = start_session(api, course, course.rep)
    ada = _rows(api, course, session.id)[STUDENT]["user_id"]
    url = f"/sessions/{session.id}/marks/{ada}"
    assert api.client.delete(url, headers=course.rep).status_code == 404
    assert _mark(api, course.rep, session.id, ada) == 200
    assert api.client.delete(url, headers=course.rep).status_code == 204
    assert _rows(api, course, session.id)[STUDENT]["state"] == "absent"


def test_during_a_live_session_an_iphone_user_can_be_marked_and_shows_as_an_arrival(
    api: Api, course: Course
) -> None:
    """ADR 0041: from the live screen's Who's missing list, while the class is open."""
    session = start_session(api, course, course.rep)
    ada = _rows(api, course, session.id)[STUDENT]["user_id"]
    assert _mark(api, course.rep, session.id, ada, "iphone") == 200
    row = _rows(api, course, session.id)[STUDENT]
    assert (row["state"], row["mark_reason"], row["mark_note"]) == ("present", "iphone", None)
    live = api.client.get(f"/sessions/{session.id}/arrivals", headers=course.rep).json()
    assert any(a["state"] == "present" for a in live["arrivals"])
    assert live["checked_in"] >= 1


def test_a_mark_can_have_no_reason_but_still_says_who(api: Api, course: Course) -> None:
    session = start_session(api, course, course.rep)
    ada = _rows(api, course, session.id)[STUDENT]["user_id"]
    assert _mark(api, course.assistant, session.id, ada, "no_reason") == 200
    row = _rows(api, course, session.id)[STUDENT]
    assert (row["state"], row["mark_reason"]) == ("present", "no_reason")
    assert row["marked_by"]
    # Undoing works the same as for any other reason.
    r = api.client.delete(f"/sessions/{session.id}/marks/{ada}", headers=course.rep)
    assert r.status_code == 204
    assert _rows(api, course, session.id)[STUDENT]["state"] == "absent"
