"""Courses of a class, who takes them, and sessions (ADR 0013)."""

import base64

from tests.integration.conftest import (
    OUTSIDER,
    REP,
    STUDENT,
    STUDENT2,
    Api,
    Course,
    LiveSession,
    start_session,
)
from tests.phone import FakePhone

# --- courses -------------------------------------------------------------------------------


def test_class_members_take_the_class_courses(api: Api, course: Course) -> None:
    rows = api.client.get("/courses", headers=api.sign_in(STUDENT)).json()
    assert [(c["code"], c["runs"], c["takes"]) for c in rows] == [("CSC401", False, True)]
    assert rows[0]["class_name"] == "CSC 2021"
    # The rep runs it and, being in the class, takes it too.
    rows = api.client.get("/courses", headers=course.rep).json()
    assert [(c["code"], c["runs"], c["takes"]) for c in rows] == [("CSC401", True, True)]
    # Another class sees nothing.
    assert api.client.get("/courses", headers=api.sign_in(OUTSIDER)).json() == []


def test_course_codes_are_unique_within_a_class(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/classes/{course.class_id}/courses",
        json={"code": "CSC401", "title": "Again"},
        headers=course.rep,
    )
    assert r.status_code == 409


def test_runner_edits_course(api: Api, course: Course) -> None:
    r = api.client.patch(
        f"/courses/{course.id}", json={"title": "Compiler Construction"}, headers=course.assistant
    )
    assert r.json()["title"] == "Compiler Construction"
    r = api.client.patch(f"/courses/{course.id}", json={"title": "X"}, headers=api.sign_in(STUDENT))
    assert r.status_code == 403


def test_course_students_default_to_the_class(api: Api, course: Course) -> None:
    rows = api.client.get(f"/courses/{course.id}/students", headers=course.rep).json()
    assert {r["email"] for r in rows} >= {REP, STUDENT, STUDENT2}
    assert {r["source"] for r in rows} == {"class"}


def test_carry_over_from_another_class(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/courses/{course.id}/students",
        json={"students": [{"email": OUTSIDER}, {"email": STUDENT}, {"email": "x@gmail.com"}]},
        headers=course.assistant,
    )
    assert r.json() == {"added": 1, "already_taking": 1, "invalid_emails": ["x@gmail.com"]}
    outsider = api.sign_in(OUTSIDER)
    rows = api.client.get("/courses", headers=outsider).json()
    assert [(c["code"], c["takes"]) for c in rows] == [("CSC401", True)]
    students = api.client.get(f"/courses/{course.id}/students", headers=course.rep).json()
    assert next(s["source"] for s in students if s["email"] == OUTSIDER) == "extra"

    # Removing the carry-over.
    r = api.client.delete(
        f"/courses/{course.id}/students/{students_id(students, OUTSIDER)}", headers=course.rep
    )
    assert r.status_code == 204
    assert api.client.get("/courses", headers=outsider).json() == []


def students_id(rows: list[dict[str, str]], email: str) -> str:
    return next(r["user_id"] for r in rows if r["email"] == email)


def test_elective_removes_a_class_member_and_can_be_undone(api: Api, course: Course) -> None:
    rows = api.client.get(f"/courses/{course.id}/students", headers=course.rep).json()
    r = api.client.delete(
        f"/courses/{course.id}/students/{students_id(rows, STUDENT)}", headers=course.rep
    )
    assert r.status_code == 204
    student = api.sign_in(STUDENT)
    assert api.client.get("/courses", headers=student).json() == []
    # Taken back by email.
    r = api.client.post(
        f"/courses/{course.id}/students",
        json={"students": [{"email": STUDENT}]},
        headers=course.rep,
    )
    assert r.json()["added"] == 1
    assert len(api.client.get("/courses", headers=student).json()) == 1


def test_remove_unknown_student_is_404(api: Api, course: Course) -> None:
    outsider = api.sign_in(OUTSIDER)
    me = api.client.get("/auth/me", headers=outsider).json()
    r = api.client.delete(f"/courses/{course.id}/students/{me['id']}", headers=course.rep)
    assert r.status_code == 404


def test_carry_over_can_check_in(api: Api, course: Course, session: LiveSession) -> None:
    from attendanz.crypto.token import window_at

    api.client.post(
        f"/courses/{course.id}/students",
        json={"students": [{"email": OUTSIDER}]},
        headers=course.rep,
    )
    outsider = api.sign_in(OUTSIDER)
    phone = FakePhone()
    api.bind(outsider, phone)
    [res] = api.checkin(outsider, phone.checkin(session=session, window=window_at(api.clock.now())))
    assert res["status"] == "accepted", res


def test_excluded_member_is_not_enrolled(api: Api, course: Course, session: LiveSession) -> None:
    from attendanz.crypto.token import window_at

    rows = api.client.get(f"/courses/{course.id}/students", headers=course.rep).json()
    api.client.delete(
        f"/courses/{course.id}/students/{students_id(rows, STUDENT)}", headers=course.rep
    )
    student = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(student, phone)
    [res] = api.checkin(student, phone.checkin(session=session, window=window_at(api.clock.now())))
    assert res["reason"] == "not_enrolled"


# --- sessions ------------------------------------------------------------------------------


def test_students_cannot_start_sessions(api: Api, course: Course) -> None:
    student = api.sign_in(STUDENT)
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=student)
    assert r.status_code == 403


def test_rep_of_another_class_cannot_start(api: Api, course: Course) -> None:
    other = api.sign_in(OUTSIDER)
    api.claim(other, "EEG/2021")
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=other)
    assert r.status_code == 403


def test_rep_and_assistant_can_both_run_sessions(api: Api, course: Course) -> None:
    s = start_session(api, course, headers=course.rep)
    assert "confirmed" not in s.body
    r = api.client.post(f"/sessions/{s.id}/end", headers=course.assistant)
    assert r.status_code == 200
    assert r.json()["ended_at"] is not None


def test_one_live_session_per_course(api: Api, course: Course, session: LiveSession) -> None:
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert r.status_code == 409


def test_session_expires_after_max_hours(api: Api, course: Course, session: LiveSession) -> None:
    api.clock.advance(api.settings.session_max_hours * 3600 + 1)
    rep = api.sign_in(REP)
    student = api.sign_in(STUDENT)
    assert api.client.get("/sessions/active", headers=student).json() == []
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=rep)
    assert r.status_code == 201


def test_broadcast_response_shape(api: Api, session: LiveSession) -> None:
    b = session.body
    assert len(base64.b64decode(b["secret"])) == 32
    assert len(b["short_id"]) == 8
    assert b["window_seconds"] == 15
    assert b["server_time_ms"] == int(api.clock.now().timestamp() * 1000)


def test_runner_can_refetch_broadcast_details(
    api: Api, course: Course, session: LiveSession
) -> None:
    r = api.client.get(f"/sessions/{session.id}/broadcast", headers=course.rep)
    assert r.status_code == 200
    assert base64.b64decode(r.json()["secret"]) == session.secret


def test_secret_never_reaches_students(api: Api, course: Course, session: LiveSession) -> None:
    student = api.sign_in(STUDENT)
    secret_b64 = session.body["secret"]

    r = api.client.get(f"/sessions/{session.id}/broadcast", headers=student)
    assert r.status_code == 403

    active = api.client.get("/sessions/active", headers=student)
    assert active.status_code == 200
    assert [s["session_id"] for s in active.json()] == [str(session.id)]
    assert secret_b64 not in active.text
    assert "secret" not in active.text

    phone = FakePhone()
    api.bind(student, phone)
    from attendanz.crypto.token import window_at

    r = api.client.post(
        "/checkins",
        json={"checkins": [phone.checkin(session=session, window=window_at(api.clock.now()))]},
        headers=student,
    )
    assert secret_b64 not in r.text

    assert api.client.get(f"/sessions/{session.id}/checkins", headers=student).status_code == 403


def test_runners_see_running_sessions_without_secret(
    api: Api, course: Course, session: LiveSession
) -> None:
    for headers in (course.rep, course.assistant):
        r = api.client.get("/sessions/running", headers=headers)
        assert r.status_code == 200
        assert [s["session_id"] for s in r.json()] == [str(session.id)]
        assert "secret" not in r.text
    # Students and other classes see nothing to run.
    for email in (STUDENT, OUTSIDER):
        assert api.client.get("/sessions/running", headers=api.sign_in(email)).json() == []
    api.client.post(f"/sessions/{session.id}/end", headers=course.rep)
    assert api.client.get("/sessions/running", headers=course.rep).json() == []


def test_active_sessions_only_for_enrolled_students(api: Api, session: LiveSession) -> None:
    outsider = api.sign_in(OUTSIDER)
    assert api.client.get("/sessions/active", headers=outsider).json() == []


def test_runner_sees_attendance(api: Api, course: Course, session: LiveSession) -> None:
    from attendanz.crypto.token import window_at

    student = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(student, phone)
    api.checkin(student, phone.checkin(session=session, window=window_at(api.clock.now())))
    rows = api.client.get(f"/sessions/{session.id}/checkins", headers=course.rep).json()
    assert sorted((r["matric_no"], r["status"]) for r in rows) == [
        ("CSC/2021/002", "accepted"),  # the assistant, who started it (ADR 0023)
        ("CSC/2021/045", "accepted"),
    ]
    assert "ip_address" not in rows[0]


# --- devices -------------------------------------------------------------------------------


def test_device_key_must_be_p256(api: Api) -> None:
    student = api.sign_in(STUDENT)
    r = api.client.post("/devices", json={"public_key": "bm90IGEga2V5"}, headers=student)
    assert r.status_code == 400


def test_first_device_active_second_pending(api: Api) -> None:
    student = api.sign_in(STUDENT)
    assert api.bind(student, FakePhone())["status"] == "active"
    assert api.bind(student, FakePhone())["status"] == "pending_reverification"
    assert api.bind(student, FakePhone())["status"] == "pending_reverification"
