"""Timetable: weekly slots, planned lectures, cancellations, extras (ADR 0014).

The test clock starts on Thursday 2026-12-03 at 10:00 Nigerian time (09:00 UTC).
"""

from typing import Any

from tests.integration.conftest import STUDENT, Api, Course

DECEMBER = {"semester_start": "2026-12-01", "semester_end": "2026-12-31"}
THURSDAY_10_12 = {"weekday": 4, "start": "10:00", "end": "12:00", "venue": " LT  1 "}


def _setup(api: Api, course: Course, slot: dict[str, Any] = THURSDAY_10_12) -> str:
    r = api.client.patch(f"/classes/{course.class_id}", json=DECEMBER, headers=course.rep)
    assert r.status_code == 200, r.text
    r = api.client.post(f"/courses/{course.id}/slots", json=slot, headers=course.rep)
    assert r.status_code == 201, r.text
    slot_id: str = r.json()["id"]
    return slot_id


def _lectures(api: Api, headers: dict[str, str], days: int = 31) -> list[dict[str, Any]]:
    r = api.client.get(f"/lectures?days={days}", headers=headers)
    assert r.status_code == 200, r.text
    rows: list[dict[str, Any]] = r.json()
    return rows


def test_slot_and_semester_plan_the_lectures(api: Api, course: Course) -> None:
    _setup(api, course)
    rows = _lectures(api, api.sign_in(STUDENT))
    assert [r["date"] for r in rows] == [
        "2026-12-03",
        "2026-12-10",
        "2026-12-17",
        "2026-12-24",
        "2026-12-31",
    ]
    first = rows[0]
    assert first["starts_at"] == "2026-12-03T09:00:00Z"  # 10:00 WAT
    assert first["ends_at"] == "2026-12-03T11:00:00Z"
    assert (first["venue"], first["course_code"], first["takes"], first["runs"]) == (
        "LT 1",
        "CSC401",
        True,
        False,
    )
    assert not first["cancelled"] and first["session_id"] is None


def test_no_lectures_without_semester_dates(api: Api, course: Course) -> None:
    r = api.client.post(f"/courses/{course.id}/slots", json=THURSDAY_10_12, headers=course.rep)
    assert r.status_code == 201
    assert _lectures(api, course.rep) == []


def test_editing_a_slot_moves_future_lectures_and_keeps_cancellations(
    api: Api, course: Course
) -> None:
    slot_id = _setup(api, course)
    second = _lectures(api, course.rep)[1]
    r = api.client.post(f"/lectures/{second['id']}/cancel", headers=course.assistant)
    assert r.json()["cancelled"] is True

    later = {**THURSDAY_10_12, "start": "11:00", "end": "13:00", "venue": "LT2"}
    r = api.client.patch(f"/slots/{slot_id}", json=later, headers=course.rep)
    assert r.status_code == 200, r.text
    rows = _lectures(api, course.rep)
    assert {r["starts_at"][11:16] for r in rows} == {"10:00"}  # 11:00 WAT
    assert [r["cancelled"] for r in rows] == [False, True, False, False, False]
    assert {r["venue"] for r in rows} == {"LT2"}

    # Restoring the cancelled one.
    r = api.client.post(f"/lectures/{second['id']}/restore", headers=course.rep)
    assert r.json()["cancelled"] is False


def test_moving_a_slot_to_another_day(api: Api, course: Course) -> None:
    slot_id = _setup(api, course)
    r = api.client.patch(
        f"/slots/{slot_id}", json={**THURSDAY_10_12, "weekday": 5}, headers=course.rep
    )
    assert r.status_code == 200
    assert [r["date"] for r in _lectures(api, course.rep)] == [
        "2026-12-04",
        "2026-12-11",
        "2026-12-18",
        "2026-12-25",
    ]


def test_past_lectures_and_lectures_with_attendance_stay(api: Api, course: Course) -> None:
    slot_id = _setup(api, course)
    today = _lectures(api, course.rep)[0]
    r = api.client.post(
        "/sessions",
        json={"course_id": course.id, "lecture_id": today["id"]},
        headers=course.rep,
    )
    assert r.status_code == 201, r.text
    api.client.post(f"/sessions/{r.json()['session_id']}/end", headers=course.rep)

    # The slot is deleted: future lectures go, the one with attendance stays.
    assert api.client.delete(f"/slots/{slot_id}", headers=course.rep).status_code == 204
    rows = _lectures(api, course.rep)
    assert [(r["date"], r["session_id"] is not None) for r in rows] == [("2026-12-03", True)]


def test_shorter_semester_drops_later_lectures(api: Api, course: Course) -> None:
    _setup(api, course)
    r = api.client.patch(
        f"/classes/{course.class_id}",
        json={"semester_start": "2026-12-01", "semester_end": "2026-12-15"},
        headers=course.rep,
    )
    assert r.status_code == 200
    assert [r["date"] for r in _lectures(api, course.rep)] == ["2026-12-03", "2026-12-10"]


def test_semester_dates_must_make_sense(api: Api, course: Course) -> None:
    for body in (
        {"semester_start": "2026-12-01"},
        {"semester_start": "2026-12-10", "semester_end": "2026-12-01"},
        {"semester_start": "2026-01-01", "semester_end": "2027-01-01"},
    ):
        r = api.client.patch(f"/classes/{course.class_id}", json=body, headers=course.rep)
        assert r.status_code == 422, body


def test_slot_end_after_start(api: Api, course: Course) -> None:
    bad = {**THURSDAY_10_12, "start": "12:00", "end": "10:00"}
    r = api.client.post(f"/courses/{course.id}/slots", json=bad, headers=course.rep)
    assert r.status_code == 422
    r = api.client.post(
        f"/courses/{course.id}/slots", json={**THURSDAY_10_12, "weekday": 8}, headers=course.rep
    )
    assert r.status_code == 422


def test_students_cannot_change_the_timetable(api: Api, course: Course) -> None:
    slot_id = _setup(api, course)
    student = api.sign_in(STUDENT)
    lecture = _lectures(api, student)[0]
    for method, path, body in [
        ("post", f"/courses/{course.id}/slots", THURSDAY_10_12),
        ("patch", f"/slots/{slot_id}", THURSDAY_10_12),
        ("delete", f"/slots/{slot_id}", None),
        ("get", f"/courses/{course.id}/slots", None),
        ("post", f"/lectures/{lecture['id']}/cancel", None),
        (
            "post",
            f"/courses/{course.id}/lectures",
            {"date": "2026-12-05", "start": "08:00", "end": "09:00"},
        ),
        ("patch", f"/classes/{course.class_id}", DECEMBER),
    ]:
        r = api.client.request(method, path, json=body, headers=student)
        assert r.status_code == 403, path


def test_extra_lecture(api: Api, course: Course) -> None:
    _setup(api, course)
    r = api.client.post(
        f"/courses/{course.id}/lectures",
        json={"date": "2026-12-05", "start": "08:00", "end": "09:00", "venue": "Lab"},
        headers=course.assistant,
    )
    assert r.status_code == 201, r.text
    assert r.json()["extra"] is True
    dates = [r["date"] for r in _lectures(api, course.rep)]
    assert dates[:2] == ["2026-12-03", "2026-12-05"]
    # Not in the past.
    r = api.client.post(
        f"/courses/{course.id}/lectures",
        json={"date": "2026-12-02", "start": "08:00", "end": "09:00"},
        headers=course.rep,
    )
    assert r.status_code == 400


# --- starting a lecture --------------------------------------------------------------------


def _start(api: Api, course: Course, lecture_id: str | None) -> Any:
    return api.client.post(
        "/sessions", json={"course_id": course.id, "lecture_id": lecture_id}, headers=course.rep
    )


def test_start_todays_lecture(api: Api, course: Course) -> None:
    _setup(api, course)
    today = _lectures(api, course.rep)[0]
    r = _start(api, course, today["id"])
    assert r.status_code == 201, r.text
    assert r.json()["lecture_id"] == today["id"]
    row = _lectures(api, api.sign_in(STUDENT))[0]
    assert (row["live"], row["session_id"]) == (True, r.json()["session_id"])
    # Attendance taken: it can no longer be cancelled.
    r = api.client.post(f"/lectures/{today['id']}/cancel", headers=course.rep)
    assert r.status_code == 409


def test_start_up_to_15_minutes_early(api: Api, course: Course) -> None:
    _setup(api, course, {**THURSDAY_10_12, "start": "10:15", "end": "11:00"})
    lecture = _lectures(api, course.rep)[0]
    assert _start(api, course, lecture["id"]).status_code == 201


def test_too_early(api: Api, course: Course) -> None:
    _setup(api, course, {**THURSDAY_10_12, "start": "10:16", "end": "11:00"})
    lecture = _lectures(api, course.rep)[0]
    r = _start(api, course, lecture["id"])
    assert r.status_code == 409
    assert "too early" in r.json()["detail"]


def test_next_weeks_lecture_cannot_start_now(api: Api, course: Course) -> None:
    _setup(api, course)
    assert _start(api, course, _lectures(api, course.rep)[1]["id"]).status_code == 409


def test_cancelled_or_finished_lecture_cannot_start(api: Api, course: Course) -> None:
    _setup(api, course, {**THURSDAY_10_12, "start": "08:00", "end": "09:00"})
    over = _lectures(api, course.rep)[0]
    r = _start(api, course, over["id"])
    assert r.status_code == 409 and "over" in r.json()["detail"]

    _setup(api, course)
    today = next(
        r for r in _lectures(api, course.rep) if r["starts_at"].startswith("2026-12-03T09")
    )
    api.client.post(f"/lectures/{today['id']}/cancel", headers=course.rep)
    r = _start(api, course, today["id"])
    assert r.status_code == 409 and "cancelled" in r.json()["detail"]


def test_lecture_of_another_course_is_refused(api: Api, course: Course) -> None:
    _setup(api, course)
    lecture = _lectures(api, course.rep)[0]
    r = api.client.post(
        f"/classes/{course.class_id}/courses",
        json={"code": "CSC402", "title": "Other"},
        headers=course.rep,
    )
    other = r.json()["id"]
    r = api.client.post(
        "/sessions", json={"course_id": other, "lecture_id": lecture["id"]}, headers=course.rep
    )
    assert r.status_code == 404


def test_unscheduled_session_any_time(api: Api, course: Course) -> None:
    _setup(api, course)
    r = _start(api, course, None)
    assert r.status_code == 201
    assert r.json()["lecture_id"] is None
