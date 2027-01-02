"""Selfies, enrolment photos and the review queue (ADR 0020)."""

import uuid
from typing import Any

import pytest
from sqlalchemy import text

from attendanz.crypto.token import window_at
from attendanz.selfies import GESTURES, gesture_for, tutorial_sampled
from tests.integration.conftest import (
    ASSISTANT,
    OUTSIDER,
    REP,
    STUDENT,
    STUDENT2,
    Api,
    Course,
    LiveSession,
    start_session,
)
from tests.integration.test_checkins import flags_of
from tests.phone import FakePhone, b64, jpeg

Ada = tuple[dict[str, str], FakePhone]


@pytest.fixture
def ada(api: Api) -> Ada:
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    return headers, phone


def _checkin(
    api: Api, who: Ada, session: LiveSession, selfie: bytes | None = None, **kw: Any
) -> dict[str, Any]:
    headers, phone = who
    item = phone.checkin(session=session, window=window_at(api.clock.now()), selfie=selfie, **kw)
    [res] = api.checkin(headers, item)
    return res


def _test_checkin(
    api: Api, course: Course, who: Ada, selfie: bytes | None = None
) -> dict[str, Any]:
    session = start_session(api, course, tier="test")
    return _checkin(api, who, session, selfie or jpeg(), signals=("audio", "ble"))


def _queue(api: Api, headers: dict[str, str]) -> list[dict[str, Any]]:
    r = api.client.get("/reviews", headers=headers)
    assert r.status_code == 200, r.text
    out: list[dict[str, Any]] = r.json()
    return out


def _decide(api: Api, headers: dict[str, str], checkin_id: str, verdict: str) -> Any:
    return api.client.post(f"/reviews/{checkin_id}", json={"verdict": verdict}, headers=headers)


def _count(api: Api, table: str) -> int:
    with api.engine.connect() as conn:
        return int(conn.execute(text(f"SELECT count(*) FROM {table}")).scalar_one())  # noqa: S608


# --- selfies at check-in ---------------------------------------------------------------------


def test_selfie_is_stored_encrypted_and_shown_to_reviewers_only(
    api: Api, course: Course, ada: Ada
) -> None:
    photo = jpeg(b"ada's face")
    res = _test_checkin(api, course, ada, photo)
    assert res["status"] == "pending_review"
    with api.engine.connect() as conn:
        stored = conn.execute(text("SELECT data_enc FROM selfies")).scalar_one()
    assert b"ada's face" not in bytes(stored)

    url = f"/reviews/{res['checkin_id']}/selfie"
    r = api.client.get(url, headers=course.assistant)
    assert (r.status_code, r.content) == (200, photo)
    assert r.headers["cache-control"] == "no-store"
    assert api.client.get(url, headers=ada[0]).status_code == 403
    assert api.client.get(url, headers=api.sign_in(STUDENT2)).status_code == 403


def test_a_selfie_nobody_asked_for_is_not_kept(api: Api, session: LiveSession, ada: Ada) -> None:
    res = _checkin(api, ada, session, jpeg())
    assert res["status"] == "accepted"
    assert _count(api, "selfies") == 0


def test_the_signature_covers_the_selfie(api: Api, course: Course, ada: Ada) -> None:
    headers, phone = ada
    session = start_session(api, course, tier="test")
    window = window_at(api.clock.now())
    swapped = phone.checkin(
        session=session, window=window, signals=("audio", "ble"), selfie=jpeg(b"one")
    )
    swapped["selfie"] = b64(jpeg(b"another"))
    added = phone.checkin(session=session, window=window, signals=("audio", "ble"))
    added["selfie"] = b64(jpeg())
    results = api.checkin(headers, swapped, added)
    assert [r["reason"] for r in results] == ["bad_signature", "bad_signature"]


def test_only_a_small_jpeg_is_taken(api: Api, course: Course, ada: Ada) -> None:
    session = start_session(api, course, tier="test")
    for bad in (b"not a picture", jpeg(b"x" * 200_000)):
        assert _checkin(api, ada, session, bad)["reason"] == "malformed"


def test_no_selfie_without_the_current_consent(api: Api, course: Course, ada: Ada) -> None:
    with api.engine.begin() as conn:
        conn.execute(text("UPDATE users SET consent_version = 'old'"))
    res = _test_checkin(api, course, ada)
    assert flags_of(api, res) == ["selfie_missing"]
    assert _count(api, "selfies") == 0


def test_a_fifth_of_a_tutorial_is_asked(api: Api, course: Course, ada: Ada) -> None:
    headers, _ = ada
    me = uuid.UUID(api.client.get("/auth/me", headers=headers).json()["id"])
    session = start_session(api, course, tier="tutorial")
    res = _checkin(api, ada, session)
    if tutorial_sampled(session.short_id, me):
        assert flags_of(api, res) == ["selfie_missing"]
    else:
        assert res["status"] == "accepted"

    sample = sum(tutorial_sampled(n, me) for n in range(5000))
    assert 900 < sample < 1100
    assert {gesture_for(n, me) for n in range(200)} == set(GESTURES)


# --- the review queue ------------------------------------------------------------------------


def test_queue_says_why_and_which_gesture(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    [item] = _queue(api, course.assistant)
    assert item["checkin_id"] == res["checkin_id"]
    assert item["course_code"] == "CSC401"
    assert item["matric_no"] == "CSC/2021/045"
    assert item["flags"] == ["selfie_to_review"]
    assert item["gesture"] in GESTURES
    assert item["has_enrolment_photo"] is False
    assert _queue(api, ada[0]) == []  # not a reviewer


def test_match_accepts_and_deletes_the_selfie(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    r = _decide(api, course.assistant, res["checkin_id"], "match")
    assert r.json() == {"status": "accepted", "device_reverified": False}
    assert _count(api, "selfies") == 0
    assert _queue(api, course.rep) == []


def test_no_match_refuses_and_can_be_corrected(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    assert _decide(api, course.rep, res["checkin_id"], "no_match").json()["status"] == "rejected"
    assert _decide(api, course.rep, res["checkin_id"], "match").json()["status"] == "accepted"
    assert _count(api, "reviews") == 1


def test_unsure_goes_to_someone_else(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    r = _decide(api, course.assistant, res["checkin_id"], "unsure")
    assert r.json()["status"] == "pending_review"
    assert _count(api, "selfies") == 1
    assert _queue(api, course.assistant) == []
    [item] = _queue(api, course.rep)
    assert item["unsure_count"] == 1


def test_nobody_reviews_their_own(api: Api, course: Course) -> None:
    phone = FakePhone()
    api.bind(course.rep, phone)
    session = start_session(api, course)
    res = _checkin(api, (course.rep, phone), session)
    assert flags_of(api, res) == ["class_rep_self_checkin"]
    assert _queue(api, course.rep) == []
    assert _decide(api, course.rep, res["checkin_id"], "match").status_code == 403
    assert _decide(api, course.assistant, res["checkin_id"], "match").status_code == 200


def test_outsiders_and_accepted_check_ins(
    api: Api, course: Course, session: LiveSession, ada: Ada
) -> None:
    res = _checkin(api, ada, session)
    assert res["status"] == "accepted"
    # The machine accepted it: not up for review.
    assert _decide(api, course.rep, res["checkin_id"], "no_match").status_code == 409
    assert _decide(api, api.sign_in(OUTSIDER), res["checkin_id"], "match").status_code == 403
    assert _decide(api, ada[0], res["checkin_id"], "match").status_code == 403


def test_a_match_on_a_new_phone_reverifies_it(
    api: Api, course: Course, session: LiveSession, ada: Ada
) -> None:
    headers, _ = ada
    new_phone = FakePhone()
    api.bind(headers, new_phone)
    res = _checkin(api, (headers, new_phone), session, jpeg())
    assert flags_of(api, res) == ["device_pending_reverification", "selfie_to_review"]
    r = _decide(api, course.assistant, res["checkin_id"], "match")
    assert r.json() == {"status": "accepted", "device_reverified": True}
    assert api.client.get("/devices/current", headers=headers).json()["status"] == "active"


def test_a_match_without_a_selfie_does_not_reverify(
    api: Api, course: Course, session: LiveSession, ada: Ada
) -> None:
    headers, _ = ada
    new_phone = FakePhone()
    api.bind(headers, new_phone)
    res = _checkin(api, (headers, new_phone), session)
    r = _decide(api, course.assistant, res["checkin_id"], "match")
    assert r.json() == {"status": "accepted", "device_reverified": False}


def test_an_unreviewed_selfie_is_deleted_after_a_week(api: Api, course: Course, ada: Ada) -> None:
    res = _test_checkin(api, course, ada)
    api.clock.advance(seconds=8 * 24 * 3600)
    [item] = _queue(api, api.sign_in(REP))
    assert (item["checkin_id"], item["gesture"]) == (res["checkin_id"], None)
    assert _count(api, "selfies") == 0


# --- enrolment photos ------------------------------------------------------------------------


def _submit(api: Api, headers: dict[str, str], photo: bytes) -> Any:
    return api.client.put("/me/photo", json={"photo": b64(photo)}, headers=headers)


def test_enrolment_photo_is_approved_by_a_rep(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=ada).json()["id"]
    assert api.client.get("/me/photo", headers=ada).json()["status"] == "none"
    photo = jpeg(b"enrolment")
    assert _submit(api, ada, photo).json()["status"] == "pending"

    [waiting] = api.client.get("/photos/pending", headers=course.rep).json()
    assert waiting["user_id"] == me
    assert api.client.get(f"/photos/{me}", headers=course.rep).content == photo
    r = api.client.post(f"/photos/{me}", json={"approve": True}, headers=course.assistant)
    assert r.json()["status"] == "approved"
    assert api.client.get("/photos/pending", headers=course.rep).json() == []
    # Approved: whoever holds the phone cannot swap it.
    assert _submit(api, ada, jpeg(b"someone else")).status_code == 409


def test_who_may_see_and_approve_a_photo(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=ada).json()["id"]
    _submit(api, ada, jpeg())
    for other in (api.sign_in(STUDENT2), api.sign_in(OUTSIDER)):
        assert api.client.get(f"/photos/{me}", headers=other).status_code == 404
        r = api.client.post(f"/photos/{me}", json={"approve": True}, headers=other)
        assert r.status_code == 403
    r = api.client.post(f"/photos/{me}", json={"approve": True}, headers=ada)
    assert r.status_code == 403


def test_the_class_reps_own_photo_is_trusted(api: Api, course: Course) -> None:
    """ADR 0040: a class often has one rep and nobody else who could approve them."""
    me = api.client.get("/auth/me", headers=course.rep).json()["id"]
    assert _submit(api, course.rep, jpeg()).json()["status"] == "approved"
    assert api.client.get("/me/photo", headers=course.rep).json()["status"] == "approved"
    assert api.client.get("/photos/pending", headers=api.sign_in(ASSISTANT)).json() == []
    # Still nobody approves their own photo by hand.
    r = api.client.post(f"/photos/{me}", json={"approve": True}, headers=course.rep)
    assert r.status_code == 403


def test_a_student_sees_only_their_own_photo(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    assert api.client.get("/me/photo/image", headers=ada).status_code == 404
    photo = jpeg(b"ada")
    _submit(api, ada, photo)
    r = api.client.get("/me/photo/image", headers=ada)
    assert r.status_code == 200 and r.content == photo
    assert r.headers["content-type"] == "image/jpeg"
    assert api.client.get("/me/photo/image", headers=course.rep).status_code == 404  # not Ada's


def test_an_assistants_photo_still_needs_the_rep(api: Api, course: Course) -> None:
    assistant = api.sign_in(ASSISTANT)
    me = api.client.get("/auth/me", headers=assistant).json()["id"]
    assert _submit(api, assistant, jpeg()).json()["status"] == "pending"
    [waiting] = api.client.get("/photos/pending", headers=course.rep).json()
    assert waiting["user_id"] == me


def test_a_reps_photo_left_waiting_before_the_change_is_trusted_when_seen(
    api: Api, course: Course
) -> None:
    _submit(api, course.rep, jpeg())
    with api.engine.begin() as conn:  # as it was before ADR 0040
        conn.execute(text("update enrolment_photos set status = 'pending', decided_by = null"))
    assert api.client.get("/me/photo", headers=course.rep).json()["status"] == "approved"


def test_a_rejected_or_deleted_photo_is_gone(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=ada).json()["id"]
    _submit(api, ada, jpeg())
    api.client.post(f"/photos/{me}", json={"approve": False}, headers=course.rep)
    assert api.client.get("/me/photo", headers=ada).json()["status"] == "rejected"
    assert api.client.get(f"/photos/{me}", headers=course.rep).status_code == 404
    assert _submit(api, ada, jpeg()).json()["status"] == "pending"
    assert api.client.delete("/me/photo", headers=ada).status_code == 204
    assert _count(api, "enrolment_photos") == 0


def test_photo_needs_consent_and_a_jpeg(api: Api, course: Course) -> None:
    ada = api.sign_in(STUDENT)
    assert _submit(api, ada, b"nonsense").status_code == 422
    with api.engine.begin() as conn:
        conn.execute(text("UPDATE users SET consent_version = 'old'"))
    assert _submit(api, ada, jpeg()).status_code == 403
