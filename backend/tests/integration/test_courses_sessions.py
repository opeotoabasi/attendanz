"""Courses, class reps and sessions: who may do what (ADR 0003)."""

import base64

from tests.integration.conftest import (
    LECTURER,
    OUTSIDER,
    REP,
    STUDENT,
    Api,
    Course,
    LiveSession,
    start_session,
)
from tests.phone import FakePhone

# --- class rep flow ------------------------------------------------------------------------


def test_student_creates_course_as_unconfirmed_rep_then_lecturer_confirms(api: Api) -> None:
    rep = api.sign_in(REP)
    r = api.client.post("/courses", json={"code": "mth201", "title": "Linear Algebra"}, headers=rep)
    assert r.status_code == 201
    course = r.json()
    assert course["my_role"] == "class_rep"
    assert course["confirmed"] is False

    # Sessions are allowed before confirmation, but marked unconfirmed.
    r = api.client.post("/sessions", json={"course_id": course["id"]}, headers=rep)
    assert r.status_code == 201
    assert r.json()["confirmed"] is False
    api.client.post(f"/sessions/{r.json()['session_id']}/end", headers=rep)

    # Rep invites the lecturer; only a staff email is accepted.
    bad = api.client.post(
        f"/courses/{course['id']}/lecturer-invites", json={"email": STUDENT}, headers=rep
    )
    assert bad.status_code == 400
    r = api.client.post(
        f"/courses/{course['id']}/lecturer-invites", json={"email": LECTURER}, headers=rep
    )
    assert r.status_code == 201

    lecturer = api.sign_in(LECTURER)
    invites = api.client.get("/invites", headers=lecturer).json()
    assert [i["course_code"] for i in invites] == ["MTH201"]
    r = api.client.post(f"/courses/{course['id']}/accept-invite", headers=lecturer)
    assert r.json()["my_role"] == "lecturer"
    assert api.client.get("/invites", headers=lecturer).json() == []

    # Lecturer confirms the rep; the rep's next session is confirmed.
    r = api.client.post(
        f"/courses/{course['id']}/class-reps", json={"email": REP}, headers=lecturer
    )
    assert r.json()["confirmed"] is True
    r = api.client.post("/sessions", json={"course_id": course["id"]}, headers=rep)
    assert r.json()["confirmed"] is True


def test_only_invited_staff_can_accept(api: Api, course: Course) -> None:
    stranger = api.sign_in("someone.else@staff.example.edu.ng")
    r = api.client.post(f"/courses/{course.id}/accept-invite", headers=stranger)
    assert r.status_code == 404
    student = api.sign_in(STUDENT)
    assert (
        api.client.post(f"/courses/{course.id}/accept-invite", headers=student).status_code == 403
    )


def test_lecturer_removes_rep(api: Api, course: Course) -> None:
    members = api.client.get(f"/courses/{course.id}/members", headers=course.lecturer).json()
    rep_id = next(m["user_id"] for m in members if m["role"] == "class_rep")
    r = api.client.delete(f"/courses/{course.id}/class-reps/{rep_id}", headers=course.lecturer)
    assert r.status_code == 204
    # Now an ordinary student: can no longer start sessions.
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert r.status_code == 403


def test_rep_cannot_appoint_or_remove_reps(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/courses/{course.id}/class-reps", json={"email": STUDENT}, headers=course.rep
    )
    assert r.status_code == 403


def test_students_cannot_manage_course(api: Api, course: Course) -> None:
    student = api.sign_in(STUDENT)
    for method, path, body in [
        ("post", f"/courses/{course.id}/enrolments", {"students": [{"email": OUTSIDER}]}),
        ("post", f"/courses/{course.id}/lecturer-invites", {"email": LECTURER}),
        ("get", f"/courses/{course.id}/members", None),
    ]:
        r = api.client.request(method, path, json=body, headers=student)
        assert r.status_code == 403, path


def test_enrolment_reports_invalid_and_duplicates(api: Api, course: Course) -> None:
    r = api.client.post(
        f"/courses/{course.id}/enrolments",
        json={
            "students": [
                {"email": STUDENT},
                {"email": OUTSIDER},
                {"email": "x@gmail.com"},
                {"email": LECTURER},
            ]
        },
        headers=course.rep,
    )
    assert r.json() == {
        "added": 1,
        "already_enrolled": 1,
        "invalid_emails": ["x@gmail.com", LECTURER],
    }


def test_enrolled_placeholder_completes_on_first_sign_in(api: Api, course: Course) -> None:
    """Enrolment created Ada's account without consent; signing in completes it."""
    headers = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=headers).json()
    assert me["name"] == "Ada"
    courses = api.client.get("/courses", headers=headers).json()
    assert [(c["code"], c["my_role"]) for c in courses] == [("CSC401", "student")]


# --- sessions ------------------------------------------------------------------------------


def test_students_cannot_start_sessions(api: Api, course: Course) -> None:
    student = api.sign_in(STUDENT)
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=student)
    assert r.status_code == 403


def test_lecturer_of_another_course_cannot_start(api: Api, course: Course) -> None:
    other = api.sign_in("someone.else@staff.example.edu.ng")
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=other)
    assert r.status_code == 403


def test_rep_and_lecturer_can_both_run_sessions(api: Api, course: Course) -> None:
    s = start_session(api, course, headers=course.rep)
    assert s.body["confirmed"] is True
    r = api.client.post(f"/sessions/{s.id}/end", headers=course.lecturer)
    assert r.status_code == 200
    assert r.json()["ended_at"] is not None


def test_one_live_session_per_course(api: Api, course: Course, session: LiveSession) -> None:
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=course.rep)
    assert r.status_code == 409


def test_session_expires_after_max_hours(api: Api, course: Course, session: LiveSession) -> None:
    api.clock.advance(api.settings.session_max_hours * 3600 + 1)
    lecturer = api.sign_in(LECTURER)
    student = api.sign_in(STUDENT)
    assert api.client.get("/sessions/active", headers=student).json() == []
    r = api.client.post("/sessions", json={"course_id": course.id}, headers=lecturer)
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
    for headers in (course.lecturer, course.rep):
        r = api.client.get("/sessions/running", headers=headers)
        assert r.status_code == 200
        assert [s["session_id"] for s in r.json()] == [str(session.id)]
        assert "secret" not in r.text
    # Students (even enrolled) and outsiders see nothing to run.
    for email in (STUDENT, OUTSIDER):
        assert api.client.get("/sessions/running", headers=api.sign_in(email)).json() == []
    api.client.post(f"/sessions/{session.id}/end", headers=course.lecturer)
    assert api.client.get("/sessions/running", headers=course.lecturer).json() == []


def test_active_sessions_only_for_enrolled_students(api: Api, session: LiveSession) -> None:
    outsider = api.sign_in(OUTSIDER)
    assert api.client.get("/sessions/active", headers=outsider).json() == []


def test_lecturer_sees_attendance(api: Api, course: Course, session: LiveSession) -> None:
    from attendanz.crypto.token import window_at

    student = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(student, phone)
    api.checkin(
        student,
        phone.checkin(session=session, window=window_at(api.clock.now())),
    )
    rows = api.client.get(f"/sessions/{session.id}/checkins", headers=course.lecturer).json()
    assert [(r["matric_no"], r["status"]) for r in rows] == [("CSC/2021/045", "accepted")]
    assert "ip_address" not in rows[0]


# --- devices -------------------------------------------------------------------------------


def test_only_students_bind_devices(api: Api, course: Course) -> None:
    r = api.client.post(
        "/devices", json={"public_key": FakePhone().public_key_b64}, headers=course.lecturer
    )
    assert r.status_code == 403


def test_device_key_must_be_p256(api: Api) -> None:
    student = api.sign_in(STUDENT)
    r = api.client.post("/devices", json={"public_key": "bm90IGEga2V5"}, headers=student)
    assert r.status_code == 400


def test_first_device_active_second_pending(api: Api) -> None:
    student = api.sign_in(STUDENT)
    assert api.bind(student, FakePhone())["status"] == "active"
    assert api.bind(student, FakePhone())["status"] == "pending_reverification"
    assert api.bind(student, FakePhone())["status"] == "pending_reverification"
