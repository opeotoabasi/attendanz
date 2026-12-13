"""Joining with no school email, and two accounts claiming one matric number (ADR 0027)."""

import base64
from typing import Any

from sqlalchemy import select
from sqlalchemy.orm import Session

from attendanz.models import EnrolmentPhoto, User
from attendanz.retention import purge_join_requests
from tests.integration.conftest import STUDENT, Api, Course
from tests.phone import jpeg

OUTSIDE = "tola.ade@example.com"
SCHOOL_LATE = "c.tola.csc2021099@student.oauife.edu.ng"


def _join(
    api: Api, email: str = OUTSIDE, matric: str = "csc/2021/099", consent: bool = True
) -> Any:
    r = api.client.post("/auth/request-code", json={"email": email, "no_school_email": True})
    assert r.status_code == 202, r.text
    return api.client.post(
        "/auth/join",
        json={
            "email": email,
            "code": api.mailer.sent[email],
            "consent": consent,
            "name": "Tola Ade",
            "matric_no": matric,
            "photo": base64.b64encode(jpeg()).decode(),
        },
    )


def _headers(r: Any) -> dict[str, str]:
    assert r.status_code == 201, r.text
    return {"Authorization": f"Bearer {r.json()['access_token']}"}


def _requests(api: Api, course: Course, headers: dict[str, str]) -> list[dict[str, Any]]:
    r = api.client.get(f"/classes/{course.class_id}/join-requests", headers=headers)
    assert r.status_code == 200, r.text
    return list(r.json())


def _decide(api: Api, course: Course, headers: dict[str, str], user_id: str, yes: bool) -> int:
    url = f"/classes/{course.class_id}/join-requests/{user_id}"
    return api.client.post(url, json={"approve": yes}, headers=headers).status_code


def test_an_outside_address_is_only_taken_to_join(api: Api, course: Course) -> None:
    r = api.client.post("/auth/request-code", json={"email": OUTSIDE})
    assert r.status_code == 400


def test_nothing_works_until_the_rep_approves(api: Api, course: Course) -> None:
    me = _headers(_join(api))
    assert api.client.get("/auth/me", headers=me).json()["waiting_for_rep"] is True
    assert api.client.get("/courses", headers=me).json() == []

    [ask] = _requests(api, course, course.rep)
    assert (ask["matric_no"], ask["school_email"], ask["held_by"]) == ("CSC/2021/099", False, None)
    photo = api.client.get(f"/photos/{ask['user_id']}", headers=course.rep)
    assert photo.status_code == 200
    assert _decide(api, course, course.assistant, ask["user_id"], True) == 204

    who = api.client.get("/auth/me", headers=me).json()
    assert (who["waiting_for_rep"], who["matric_no"]) == (False, "CSC/2021/099")
    assert [c["code"] for c in api.client.get("/courses", headers=me).json()] == ["CSC401"]
    assert api.client.get("/me/photo", headers=me).json()["status"] == "approved"
    # And they sign in again with the same address.
    api.clock.advance(3600)
    api.sign_in(OUTSIDE)


def test_a_refusal_deletes_the_account_and_photo(api: Api, course: Course) -> None:
    me = _headers(_join(api))
    [ask] = _requests(api, course, course.rep)
    assert _decide(api, course, course.rep, ask["user_id"], False) == 204
    assert api.client.get("/auth/me", headers=me).status_code == 401
    with Session(api.engine) as db:
        assert db.scalar(select(User).where(User.email == OUTSIDE)) is None
        assert db.scalars(select(EnrolmentPhoto)).all() == []


def test_students_see_no_requests(api: Api, course: Course) -> None:
    _join(api)
    r = api.client.get(f"/classes/{course.class_id}/join-requests", headers=api.sign_in(STUDENT))
    assert r.status_code == 403
    mine = api.client.get("/classes/mine", headers=course.rep).json()
    assert mine["join_requests"] == 1


def test_bad_forms_are_refused(api: Api, course: Course) -> None:
    assert _join(api, matric="2021/099").status_code == 422
    assert _join(api, matric="ABC/2021/099").status_code == 409  # no such class
    assert _join(api, consent=False).status_code == 428
    assert _join(api, email=STUDENT).status_code == 400


def test_a_matric_number_already_taken_goes_to_the_rep(api: Api, course: Course) -> None:
    impostor = _headers(_join(api, matric="CSC/2021/099"))
    [ask] = _requests(api, course, course.rep)
    assert _decide(api, course, course.rep, ask["user_id"], True) == 204

    real = api.sign_in(SCHOOL_LATE)  # the real owner of the number arrives by school email
    assert api.client.get("/auth/me", headers=real).json()["matric_no"] is None
    [conflict] = _requests(api, course, course.rep)
    assert (conflict["school_email"], conflict["held_by"]) == (True, OUTSIDE)

    assert _decide(api, course, course.rep, conflict["user_id"], True) == 204
    assert api.client.get("/auth/me", headers=real).json()["matric_no"] == "CSC/2021/099"
    other = api.client.get("/auth/me", headers=impostor).json()
    assert other["matric_no"] is None
    assert api.client.get("/courses", headers=impostor).json() == []


def test_requests_nobody_decides_are_deleted_after_30_days(api: Api, course: Course) -> None:
    _join(api)
    with Session(api.engine) as db:
        assert purge_join_requests(db, api.clock.now()) == 0
        api.clock.advance(31 * 24 * 3600)
        assert purge_join_requests(db, api.clock.now()) == 1


def test_a_typed_number_never_takes_over_a_school_email_account(api: Api, course: Course) -> None:
    api.sign_in(SCHOOL_LATE)
    _join(api)
    [ask] = _requests(api, course, course.rep)
    assert ask["held_by"] == SCHOOL_LATE
    assert _decide(api, course, course.rep, ask["user_id"], True) == 409
