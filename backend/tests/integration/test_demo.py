"""The demo class (ADR 0031): a private class for someone with no school email."""

import base64
import os
import uuid
from datetime import timedelta
from typing import Any

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from attendanz import demo
from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.token import window_at
from attendanz.models import Course, SchoolClass, User
from tests.integration.conftest import STUDENT, Api, LiveSession
from tests.integration.conftest import Course as RealCourse
from tests.phone import FakePhone

JUDGE = "judge@example.com"
SECOND = "second@example.com"


def _sign_up(api: Api, email: str = JUDGE, name: str = "Test Judge") -> dict[str, str]:
    r = api.client.post("/demo/request-code", json={"email": email})
    assert r.status_code == 202, r.text
    r = api.client.post(
        "/demo/start",
        json={"email": email, "code": api.mailer.sent[email], "name": name, "consent": True},
    )
    assert r.status_code == 201, r.text
    return {"Authorization": f"Bearer {r.json()['access_token']}"}


def _get(api: Api, path: str, headers: dict[str, str]) -> Any:
    r = api.client.get(path, headers=headers)
    assert r.status_code == 200, f"{path}: {r.text}"
    return r.json()


def _become_rep(api: Api, headers: dict[str, str], rep: bool = True) -> Any:
    r = api.client.post("/demo/role", json={"rep": rep}, headers=headers)
    assert r.status_code == 200, r.text
    return r.json()


def _course_id(api: Api, headers: dict[str, str]) -> str:
    (course,) = _get(api, "/courses", headers)
    return str(course["id"])


def _start(api: Api, headers: dict[str, str], tier: str = "open") -> Any:
    return api.client.post(
        "/sessions", json={"course_id": _course_id(api, headers), "tier": tier}, headers=headers
    )


def test_a_judge_gets_a_class_of_their_own_at_once(api: Api) -> None:
    judge = _sign_up(api)
    me = _get(api, "/auth/me", judge)
    assert me["demo"] is True and me["waiting_for_rep"] is False
    klass = _get(api, "/classes/mine", judge)
    assert klass["name"] == "Demo class" and klass["my_role"] == "member"
    assert _get(api, "/me/plan", judge)["state"] == "trial"  # so the payment screens show
    (mine,) = _get(api, "/me/attendance", judge)
    assert (mine["code"], mine["held"]) == ("DEM101", 3)
    assert 0 < mine["present"] <= 3


def test_as_rep_the_made_up_classmates_arrive_one_by_one(api: Api) -> None:
    judge = _sign_up(api)
    assert _become_rep(api, judge)["my_role"] == "rep"
    r = _start(api, judge)
    assert r.status_code == 201, r.text
    session = r.json()["session_id"]
    at_once = _get(api, f"/sessions/{session}/arrivals", judge)
    assert at_once["students"] == 11 and at_once["checked_in"] == 1  # the rep, who started it
    api.clock.advance(11)
    assert _get(api, f"/sessions/{session}/arrivals", judge)["checked_in"] == 4
    api.clock.advance(120)
    done = _get(api, f"/sessions/{session}/arrivals", judge)
    assert done["checked_in"] == 9  # two never come, to be marked by hand
    rows = _get(api, f"/sessions/{session}/register", judge)
    assert sum(1 for x in rows if x["state"] == "absent") == 2
    assert _start(api, judge, "test").status_code == 409  # no selfies in the demo


def test_the_switch_goes_both_ways(api: Api) -> None:
    judge = _sign_up(api)
    _become_rep(api, judge)
    assert _get(api, "/me/plan", judge)["state"] == "free"
    assert _become_rep(api, judge, False)["my_role"] == "member"
    assert _get(api, "/me/plan", judge)["state"] == "trial"


def test_a_second_person_can_be_added_and_check_in(api: Api) -> None:
    judge = _sign_up(api)
    r = api.client.post("/demo/invite", json={"email": SECOND}, headers=judge)
    assert r.status_code == 403  # become the rep first
    _become_rep(api, judge)
    r = api.client.post("/demo/invite", json={"email": SECOND}, headers=judge)
    assert r.status_code == 201, r.text
    second = _sign_up(api, SECOND, "Second Person")
    assert _get(api, "/classes/mine", second)["id"] == _get(api, "/classes/mine", judge)["id"]
    phone = FakePhone()
    api.bind(second, phone)
    started = _start(api, judge).json()
    live = LiveSession(
        id=uuid.UUID(started["session_id"]),
        secret=base64.b64decode(started["secret"]),
        short_id=int(started["short_id"], 16),
        body=started,
    )
    [result] = api.checkin(second, phone.checkin(session=live, window=window_at(api.clock.now())))
    assert result["status"] == "accepted", result


def test_demo_people_and_real_classes_never_mix(api: Api, course: RealCourse) -> None:
    judge = _sign_up(api)
    _become_rep(api, judge)
    mine = _get(api, "/classes/mine", judge)["id"]
    # The judge cannot reach into the real class...
    for r in (
        api.client.post(
            f"/courses/{course.id}/students", json={"students": [{"email": STUDENT}]}, headers=judge
        ),
        api.client.post("/sessions", json={"course_id": course.id}, headers=judge),
        api.client.get(f"/classes/{course.class_id}/members", headers=judge),
    ):
        assert r.status_code == 403, r.text
    # ...nor pull real people into the demo one, nor take over as rep elsewhere.
    for path, body in (
        (f"/classes/{mine}/assistants", {"email": STUDENT}),
        (f"/courses/{_course_id(api, judge)}/students", {"students": [{"email": STUDENT}]}),
        ("/classes/start", None),
        ("/classes/claim", {"code": "AAAA-AAAA-AAAA"}),
    ):
        r = api.client.post(path, json=body, headers=judge)
        assert r.status_code == 403, f"{path}: {r.status_code} {r.text}"
    assert (
        api.client.post("/demo/invite", json={"email": STUDENT}, headers=judge).status_code == 409
    )
    # A real rep cannot add a demo person as a carry-over.
    r = api.client.post(
        f"/courses/{course.id}/students", json={"students": [{"email": JUDGE}]}, headers=course.rep
    )
    assert r.status_code == 200 and r.json()["invalid_emails"] == [JUDGE]
    # And a real student has no switch.
    student = api.sign_in(STUDENT)
    assert api.client.post("/demo/role", json={"rep": True}, headers=student).status_code == 403


def test_school_emails_and_real_accounts_are_refused(api: Api, course: RealCourse) -> None:
    for email, why in (
        (STUDENT, "school email"),
        ("x.y.eeg2025001@student.oauife.edu.ng", "school"),
    ):
        r = api.client.post("/demo/request-code", json={"email": email})
        assert r.status_code == 409 and why in r.json()["detail"], r.text


def test_consent_is_needed_and_the_demo_is_deleted_after_seven_days(api: Api) -> None:
    api.client.post("/demo/request-code", json={"email": JUDGE})
    r = api.client.post(
        "/demo/start",
        json={"email": JUDGE, "code": api.mailer.sent[JUDGE], "name": "No Consent"},
    )
    assert r.status_code == 428
    _sign_up(api)
    with Session(api.engine) as db:
        assert demo.purge(db, api.clock.now() + timedelta(days=6)) == 0
        assert demo.purge(db, api.clock.now() + timedelta(days=8)) == 1
        db.commit()
        for table in (User, SchoolClass, Course):
            assert db.scalar(select(func.count()).select_from(table)) == 0, table.__name__


def test_a_demo_class_can_be_made_much_bigger(api: Api) -> None:
    judge = _sign_up(api)
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == JUDGE))
        assert user is not None
        klass = demo.class_of_demo(db, user)
        added = demo.add_classmates(db, klass, 100, api.clock.now())
        db.commit()
        assert len(added) == 100
    _become_rep(api, judge)
    students = _get(api, f"/courses/{_course_id(api, judge)}/students", judge)
    assert len(students) == 1 + len(demo.NAMES) + 100
    names = [s["name"] for s in students]
    assert len(set(names)) == len(names)  # nobody twice
    matrics = [s["matric_no"] for s in students]
    assert len(set(matrics)) == len(matrics)
    # The new classmates were at the past meetings too, about three in four of them.
    held = _get(api, f"/courses/{_course_id(api, judge)}/sessions", judge)
    assert len(held) == 3
    assert all(70 <= h["present"] <= 95 for h in held), [h["present"] for h in held]


def test_adding_more_again_carries_on_and_a_real_class_is_refused(
    api: Api, course: RealCourse
) -> None:
    _sign_up(api)
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == JUDGE))
        assert user is not None
        klass = demo.class_of_demo(db, user)
        first = demo.add_classmates(db, klass, 5, api.clock.now())
        second = demo.add_classmates(db, klass, 5, api.clock.now())
        db.commit()
        assert {u.name for u in first}.isdisjoint({u.name for u in second})
        real = db.get(SchoolClass, uuid.UUID(course.class_id))
        assert real is not None
        try:
            demo.add_classmates(db, real, 5, api.clock.now())
        except demo.DemoError:
            pass
        else:
            raise AssertionError("a real class must be refused")
        for bad in (0, 501):
            try:
                demo.add_classmates(db, klass, bad, api.clock.now())
            except demo.DemoError:
                continue
            raise AssertionError(f"{bad} must be refused")


def test_extra_names_are_unique_and_never_the_first_classmates() -> None:
    names = demo.extra_names(500)
    assert len(set(names)) == 500
    assert not set(names) & set(demo.NAMES)
    assert demo.extra_names(3) == names[:3]  # the same every time


def test_a_demo_class_can_be_given_a_longer_history(api: Api) -> None:
    judge = _sign_up(api)
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == JUDGE))
        assert user is not None
        klass = demo.class_of_demo(db, user)
        demo.add_classmates(db, klass, 20, api.clock.now())
        made = demo.add_past_meetings(db, SecretBox(os.urandom(32)), klass, 5, api.clock.now())
        db.commit()
        assert len(made) == 5
        assert max(s.started_at for s in made) < klass.created_at
    _become_rep(api, judge)
    held = _get(api, f"/courses/{_course_id(api, judge)}/sessions", judge)
    assert len(held) == 3 + 5
    everyone = 1 + len(demo.NAMES) + 20
    older = sorted(held, key=lambda h: h["started_at"])[:5]
    assert all(0.7 * everyone <= h["present"] <= 0.9 * everyone for h in older), [
        h["present"] for h in older
    ]
