"""A class taken on paper before Attendanz, entered afterwards (ADR 0037)."""

import uuid
from datetime import timedelta
from typing import Any

from sqlalchemy.orm import Session

from attendanz.models import ClassSession
from tests.integration.conftest import ASSISTANT, REP, STUDENT, STUDENT2, Api, Course


def _ids(api: Api, course: Course) -> dict[str, str]:
    api.sign_in(STUDENT)
    api.sign_in(STUDENT2)
    r = api.client.get(f"/courses/{course.id}/students", headers=course.rep)
    assert r.status_code == 200, r.text
    return {row["email"]: row["user_id"] for row in r.json()}


def _add(
    api: Api,
    course: Course,
    user_ids: list[str],
    *,
    days_ago: float = 2,
    minutes: int = 60,
    headers: dict[str, str] | None = None,
) -> Any:
    starts = api.clock.now() - timedelta(days=days_ago)
    return api.client.post(
        f"/courses/{course.id}/past-classes",
        json={"starts_at": starts.isoformat(), "minutes": minutes, "user_ids": user_ids},
        headers=headers or course.rep,
    )


def test_a_past_class_marks_the_listed_students_present(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    r = _add(api, course, [ids[STUDENT], ids[STUDENT2]])
    assert r.status_code == 201, r.text
    held = r.json()
    assert (held["present"], held["to_review"], held["on_paper"]) == (2, 0, True)

    [listed] = api.client.get(f"/courses/{course.id}/sessions", headers=course.rep).json()
    assert listed["session_id"] == held["session_id"] and listed["on_paper"] is True

    rows = api.client.get(f"/sessions/{held['session_id']}/register", headers=course.rep).json()
    by_email = {row["email"]: row for row in rows}
    for email in (STUDENT, STUDENT2):
        assert by_email[email]["state"] == "present"
        assert by_email[email]["mark_reason"] == "before_attendanz"
        assert by_email[email]["marked_by"]
    assert by_email[ASSISTANT]["state"] == "absent"  # only the listed students


def test_the_student_sees_it_in_their_history(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    assert _add(api, course, [ids[STUDENT]]).status_code == 201
    mine = api.client.get("/me/attendance", headers=api.sign_in(STUDENT)).json()
    [figures] = [c for c in mine if c["course_id"] == course.id]
    assert figures["present"] == 1
    assert [m["reason"] for m in figures["marked"]] == ["before_attendanz"]


def test_nobody_can_check_in_to_a_past_class(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    held = _add(api, course, [ids[STUDENT]]).json()
    with Session(api.engine) as db:
        s = db.get(ClassSession, uuid.UUID(held["session_id"]))
        assert s is not None and s.on_paper
        assert s.ended_at == s.expires_at  # born over
        assert not s.is_open(api.clock.now()) and not s.is_live(api.clock.now())


def test_the_rep_cannot_list_themselves_but_another_rep_can_mark_them(
    api: Api, course: Course
) -> None:
    ids = _ids(api, course)
    assert _add(api, course, [ids[REP], ids[STUDENT]]).status_code == 403
    held = _add(api, course, [ids[STUDENT]]).json()
    r = api.client.post(
        f"/sessions/{held['session_id']}/marks",
        json={"user_id": ids[REP], "reason": "other", "note": "was there"},
        headers=course.assistant,
    )
    assert r.status_code == 200, r.text


def test_the_reason_is_only_for_a_past_class(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    held = _add(api, course, [ids[STUDENT]]).json()
    r = api.client.post(
        f"/sessions/{held['session_id']}/marks",
        json={"user_id": ids[STUDENT2], "reason": "before_attendanz"},
        headers=course.rep,
    )
    assert r.status_code == 422


def test_bad_requests_are_refused(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    student = ids[STUDENT]
    assert _add(api, course, []).status_code == 422
    assert _add(api, course, [student], days_ago=-1).status_code == 422  # not over yet
    assert _add(api, course, [student], days_ago=400).status_code == 422  # too long ago
    assert _add(api, course, [student], minutes=5).status_code == 422
    assert _add(api, course, [student], headers=api.sign_in(STUDENT)).status_code == 403
    outsider = api.sign_in("z.musa.eeg2021099@student.oauife.edu.ng")
    assert _add(api, course, [student], headers=outsider).status_code == 403
    nobody = "00000000-0000-4000-8000-000000000000"
    assert _add(api, course, [student, nobody]).status_code == 404


def test_the_date_must_sit_inside_the_semester(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    r = api.client.patch(
        f"/classes/{course.class_id}",
        json={"semester_start": "2026-12-01", "semester_end": "2026-12-31"},
        headers=course.rep,
    )
    assert r.status_code == 200, r.text
    assert _add(api, course, [ids[STUDENT]], days_ago=1).status_code == 201
    assert _add(api, course, [ids[STUDENT]], days_ago=40).status_code == 422


def test_two_classes_cannot_overlap(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    assert _add(api, course, [ids[STUDENT]], days_ago=2, minutes=120).status_code == 201
    assert _add(api, course, [ids[STUDENT]], days_ago=2).status_code == 409
    assert _add(api, course, [ids[STUDENT]], days_ago=3).status_code == 201


def test_a_student_listed_twice_counts_once(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    r = _add(api, course, [ids[STUDENT], ids[STUDENT]])
    assert r.status_code == 201 and r.json()["present"] == 1


def test_a_past_class_can_be_removed_but_a_real_one_cannot(api: Api, course: Course) -> None:
    ids = _ids(api, course)
    held = _add(api, course, [ids[STUDENT]]).json()
    url = f"/courses/{course.id}/past-classes/{held['session_id']}"
    assert api.client.delete(url, headers=api.sign_in(STUDENT)).status_code == 403
    assert api.client.delete(url, headers=course.rep).status_code == 204
    assert api.client.get(f"/courses/{course.id}/sessions", headers=course.rep).json() == []
    assert api.client.delete(url, headers=course.rep).status_code == 404
    mine = api.client.get("/me/attendance", headers=api.sign_in(STUDENT)).json()
    [figures] = [c for c in mine if c["course_id"] == course.id]
    assert figures["present"] == 0 and figures["marked"] == []
