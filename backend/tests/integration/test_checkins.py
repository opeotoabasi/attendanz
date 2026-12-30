"""Check-in verification: freshness, replay, wrong device, offline sync and more.

Phase 1 "done when": unit + integration tests cover token freshness, replay, and
wrong-device cases. See also tests/unit/test_token.py.
"""

import base64
import logging
import os
import uuid
from datetime import timedelta

import pytest
from sqlalchemy import select, text
from sqlalchemy.orm import Session

from attendanz.crypto.token import window_at
from attendanz.models import Checkin
from attendanz.retention import purge_checkin_metadata
from tests.integration.conftest import (
    ASSISTANT,
    LECTURER,
    OUTSIDER,
    STUDENT,
    STUDENT2,
    Api,
    Course,
    LiveSession,
    start_session,
)
from tests.phone import FakePhone


@pytest.fixture
def ada(api: Api) -> tuple[dict[str, str], FakePhone]:
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    return headers, phone


def now_window(api: Api) -> int:
    return window_at(api.clock.now())


# --- the happy path ------------------------------------------------------------------------


def test_valid_checkin_accepted(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    [res] = api.checkin(headers, phone.checkin(session=session, window=now_window(api)))
    assert res["status"] == "accepted"
    assert res["score"] == 100
    assert res["offline"] is False


@pytest.mark.parametrize("offset", [-1, 1])
def test_neighbouring_window_accepted(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone], offset: int
) -> None:
    headers, phone = ada
    api.clock.advance(60)  # so window -1 is still inside the session
    w = now_window(api) + offset
    [res] = api.checkin(headers, phone.checkin(session=session, window=w))
    assert res["status"] == "accepted"


# --- freshness -----------------------------------------------------------------------------


def test_stale_token_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    item = phone.checkin(session=session, window=w)
    api.clock.advance(45)  # three windows later, not marked as queued
    [res] = api.checkin(headers, item)
    assert res["status"] == "pending_review"
    # The only proof failed, so nothing at all placed the student in the room.
    assert flags_of(api, res) == ["stale_token", "no_room_signal"]


def test_time_spent_waiting_in_line_is_not_held_against_the_student(
    api: Api,
    session: LiveSession,
    ada: tuple[dict[str, str], FakePhone],
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Under a burst a request can wait before a worker gets to it (ADR 0036). The token is
    judged as of when the request reached the server."""
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    api.clock.advance(45)  # as in the stale test: three windows by the time it is processed
    monkeypatch.setattr("attendanz.api.checkins.waited_seconds", lambda request: 45.0)
    [res] = api.checkin(headers, item)
    assert res["status"] == "accepted"
    assert flags_of(api, res) == []


def test_token_from_wrong_secret_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    [res] = api.checkin(
        headers, phone.checkin(session=session, secret=os.urandom(32), window=now_window(api))
    )
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["token_mismatch", "no_room_signal"]


def test_token_for_another_window_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """A fresh window number paired with an old token (e.g. a replayed advert)."""
    from attendanz.crypto.token import derive_token

    headers, phone = ada
    api.clock.advance(60)
    w = now_window(api)
    old = derive_token(session.secret, session.id, w - 3)
    [res] = api.checkin(headers, phone.checkin(session=session, window=w, token=old))
    assert res["status"] == "pending_review"
    assert "token_mismatch" in flags_of(api, res)


def test_checkin_after_session_ended_goes_to_review(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    api.client.post(f"/sessions/{session.id}/end", headers=course.assistant)
    api.clock.advance(600)
    [res] = api.checkin(headers, phone.checkin(session=session, window=now_window(api)))
    assert res["status"] == "pending_review"
    assert "window_outside_session" in flags_of(api, res)


def test_no_room_signal_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """GPS alone never proves the room, and a failed proof proves nothing."""
    headers, phone = ada
    [res] = api.checkin(
        headers,
        phone.checkin(
            session=session,
            window=now_window(api),
            token=os.urandom(10),
            gps="6.5244000,3.3792000,25",
        ),
    )
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["token_mismatch", "no_room_signal"]
    assert proven_of(api, res) == []


# --- replay --------------------------------------------------------------------------------


def test_replayed_nonce_rejected(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    assert api.checkin(headers, item)[0]["status"] == "accepted"
    assert api.checkin(headers, item)[0] == {
        "index": 0,
        "status": "rejected",
        "reason": "replayed_nonce",
        "session_id": str(session.id),
        "checkin_id": None,
        "score": None,
        "offline": None,
    }


def test_nonce_reuse_rejected_across_sessions(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    nonce = os.urandom(16)
    first = phone.checkin(session=session, window=now_window(api), nonce=nonce)
    assert api.checkin(headers, first)[0]["status"] == "accepted"
    api.client.post(f"/sessions/{session.id}/end", headers=course.assistant)
    s2 = start_session(api, course)
    second = phone.checkin(session=s2, window=now_window(api), nonce=nonce)
    assert api.checkin(headers, second)[0]["reason"] == "replayed_nonce"


def test_same_nonce_twice_in_one_batch(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    a, b = api.checkin(headers, item, item)
    assert a["status"] == "accepted"
    assert b["reason"] == "replayed_nonce"


def test_second_checkin_same_session_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    assert api.checkin(headers, phone.checkin(session=session, window=w))[0]["status"] == "accepted"
    [res] = api.checkin(headers, phone.checkin(session=session, window=w))
    assert res["reason"] == "already_checked_in"


# --- device binding and signatures ---------------------------------------------------------


def test_tampered_payload_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    item["gps"] = "6.5244000,3.3792000,25"  # added after signing
    assert api.checkin(headers, item)[0]["reason"] == "bad_signature"


def test_signed_with_unbound_key_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """Claims Ada's device but is signed by some other key."""
    headers, phone = ada
    impostor = FakePhone()
    item = phone.checkin(
        session=session,
        window=now_window(api),
        sign_with=impostor.key,
    )
    assert api.checkin(headers, item)[0]["reason"] == "bad_signature"


def test_unknown_device_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(
        session=session,
        window=now_window(api),
        device_id=uuid.uuid4(),
    )
    assert api.checkin(headers, item)[0]["reason"] == "unknown_device"


def test_checkin_from_another_students_phone_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """Tunde's account, but signed on Ada's phone (buddy punching): stored, reviewed."""
    _, ada_phone = ada
    tunde = api.sign_in(STUDENT2)
    api.bind(tunde, FakePhone())
    item = ada_phone.checkin(session=session, window=now_window(api))
    [res] = api.checkin(tunde, item)
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["device_not_bound_to_user"]


def test_rebound_phone_goes_to_review_and_old_phone_too(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, _ = ada
    new_phone = FakePhone()
    assert api.bind(headers, new_phone)["status"] == "pending_reverification"

    [res] = api.checkin(
        headers,
        new_phone.checkin(session=session, window=now_window(api)),
    )
    assert res["status"] == "pending_review"
    # A new phone has to be re-verified with a selfie (ADR 0020).
    assert flags_of(api, res) == ["device_pending_reverification", "selfie_missing"]


def test_revoked_phone_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, old_phone = ada
    api.bind(headers, FakePhone())  # revokes old_phone
    [res] = api.checkin(
        headers,
        old_phone.checkin(session=session, window=now_window(api)),
    )
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["device_revoked"]


# --- who may check in ----------------------------------------------------------------------


def test_not_enrolled_rejected(api: Api, session: LiveSession) -> None:
    headers = api.sign_in(OUTSIDER)
    phone = FakePhone()
    api.bind(headers, phone)
    item = phone.checkin(session=session, window=now_window(api))
    assert api.checkin(headers, item)[0]["reason"] == "not_enrolled"


def test_unknown_session_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    other = (session.short_id + 1) % 2**32
    item = phone.checkin(session=session, short_id=other, window=now_window(api))
    [res] = api.checkin(headers, item)
    assert res["reason"] == "unknown_session"
    assert res["session_id"] is None


def test_result_names_the_matched_session(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    [res] = api.checkin(headers, phone.checkin(session=session, window=now_window(api)))
    assert res["session_id"] == str(session.id)


def test_short_id_reused_later_resolves_by_window(
    api: Api, course: Course, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """Two sessions of the student's course with the same short id at different times
    (possible once the first has ended): the window decides which one is meant."""
    headers, phone = ada
    first = start_session(api, course)
    first_window = now_window(api)
    r = api.client.post(f"/sessions/{first.id}/end", headers=course.assistant)
    assert r.status_code == 200, r.text
    api.clock.advance(2 * 3600)
    headers = api.sign_in(STUDENT)
    second = start_session(api, course, api.sign_in(ASSISTANT))
    with api.engine.begin() as conn:
        conn.execute(
            text("UPDATE sessions SET short_id = :s WHERE id = :id"),
            {"s": first.short_id, "id": second.id},
        )
    second.short_id = first.short_id

    late = phone.checkin(session=first, window=first_window, queued=True)
    live = phone.checkin(session=second, window=now_window(api))
    res_late, res_live = api.checkin(headers, late, live)
    assert res_late["session_id"] == str(first.id)
    assert res_late["status"] == "accepted", res_late
    assert res_live["session_id"] == str(second.id)
    assert res_live["status"] == "accepted", res_live


def test_not_enrolled_needs_the_window_to_match_a_session(api: Api, session: LiveSession) -> None:
    """A short id from a session the student is not in, heard at the wrong time, reads as
    an unknown session rather than revealing anything about another course."""
    headers = api.sign_in(OUTSIDER)
    phone = FakePhone()
    api.bind(headers, phone)
    item = phone.checkin(session=session, window=now_window(api) - 10_000)
    assert api.checkin(headers, item)[0]["reason"] == "unknown_session"


def test_class_rep_own_checkin_goes_to_review(
    api: Api, course: Course, session: LiveSession
) -> None:
    phone = FakePhone()
    api.bind(course.rep, phone)
    [res] = api.checkin(
        course.rep,
        phone.checkin(session=session, window=now_window(api)),
    )
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["class_rep_self_checkin"]


def test_assistant_own_checkin_goes_to_review(api: Api, course: Course) -> None:
    session = start_session(api, course, course.rep)
    phone = FakePhone()
    api.bind(course.assistant, phone)
    [res] = api.checkin(course.assistant, phone.checkin(session=session, window=now_window(api)))
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["class_rep_self_checkin"]


def test_staff_cannot_submit_checkins(api: Api, course: Course, session: LiveSession) -> None:
    r = api.client.post("/checkins", json={"checkins": [{}]}, headers=api.sign_in(LECTURER))
    assert r.status_code == 403


# --- offline queue -------------------------------------------------------------------------


def test_offline_checkin_synced_later_accepted_with_lower_score(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    api.clock.advance(120)
    item = phone.checkin(session=session, window=now_window(api), queued=True)
    api.client.post(f"/sessions/{session.id}/end", headers=course.assistant)
    api.clock.advance(timedelta(hours=5).total_seconds())  # back online that evening
    headers = api.sign_in(STUDENT)  # the app refreshes its sign-in
    [res] = api.checkin(headers, item)
    assert res["status"] == "accepted"
    assert res["offline"] is True
    assert res["score"] == 80


def test_offline_checkin_after_24h_rejected(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api), queued=True)
    api.client.post(f"/sessions/{session.id}/end", headers=course.assistant)
    api.clock.advance(timedelta(hours=24, minutes=1).total_seconds())
    headers = api.sign_in(STUDENT)
    assert api.checkin(headers, item)[0]["reason"] == "offline_too_late"


def test_any_checkin_after_24h_rejected_even_if_not_marked_queued(
    api: Api, course: Course, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    api.client.post(f"/sessions/{session.id}/end", headers=course.assistant)
    api.clock.advance(timedelta(days=7).total_seconds())
    headers = api.sign_in(STUDENT)
    assert api.checkin(headers, item)[0]["reason"] == "offline_too_late"


def test_offline_checkin_with_disagreeing_phone_clock_goes_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    item = phone.checkin(
        session=session,
        window=w,
        queued=True,
        client_timestamp_ms=(w + 10) * 15_000,
    )
    api.clock.advance(600)
    [res] = api.checkin(headers, item)
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["client_time_mismatch"]


def test_offline_batch_items_are_independent(
    api: Api, course: Course, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    s1 = start_session(api, course)
    item1 = phone.checkin(session=s1, window=now_window(api), queued=True)
    api.client.post(f"/sessions/{s1.id}/end", headers=course.assistant)
    api.clock.advance(3600)
    course.assistant = api.sign_in(ASSISTANT)
    s2 = start_session(api, course)
    item2 = phone.checkin(session=s2, window=now_window(api), queued=True)
    api.clock.advance(3600)
    headers = api.sign_in(STUDENT)

    results = api.checkin(headers, item1, {"garbage": True}, item2)
    assert [r["status"] for r in results] == ["accepted", "rejected", "accepted"]
    assert results[1]["reason"] == "malformed"


def test_batch_size_limit(api: Api, ada: tuple[dict[str, str], FakePhone]) -> None:
    headers, _ = ada
    r = api.client.post("/checkins", json={"checkins": [{}] * 51}, headers=headers)
    assert r.status_code == 413


# --- privacy -------------------------------------------------------------------------------


def test_metadata_stored_then_purged_after_90_days(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api))
    r = api.client.post(
        "/checkins", json={"checkins": [item]}, headers={**headers, "User-Agent": "attendanz/0.1"}
    )
    checkin_id = r.json()["results"][0]["checkin_id"]
    with Session(api.engine) as db:
        row = db.get(Checkin, uuid.UUID(checkin_id))
        assert row is not None
        assert row.user_agent == "attendanz/0.1"
        assert row.ip_address is not None

        assert purge_checkin_metadata(db, api.clock.now() + timedelta(days=89), 90) == 0
        assert purge_checkin_metadata(db, api.clock.now() + timedelta(days=91), 90) == 1
        db.expire_all()
        row = db.get(Checkin, uuid.UUID(checkin_id))
        assert row is not None
        assert row.ip_address is None and row.user_agent is None


def test_logs_never_contain_token_nonce_or_signature(
    api: Api,
    session: LiveSession,
    ada: tuple[dict[str, str], FakePhone],
    caplog: pytest.LogCaptureFixture,
) -> None:
    headers, phone = ada
    good = phone.checkin(session=session, window=now_window(api))
    bad = phone.checkin(session=session, window=now_window(api))
    bad["gps"] = "6.5244000,3.3792000,25"
    with caplog.at_level(logging.DEBUG):
        api.checkin(headers, bad, good, good)
    assert "checkin" in caplog.text  # something was logged
    for item in (good, bad):
        secrets = [item["nonce"], item["signature"], *(p["token"] for p in item["proofs"])]
        for value in secrets:
            assert value not in caplog.text
    assert base64.b64encode(session.secret).decode() not in caplog.text


# --- helpers -------------------------------------------------------------------------------


def proven_of(api: Api, result: dict[str, object]) -> list[str]:
    with Session(api.engine) as db:
        proven = db.scalar(
            select(Checkin.proven_signals).where(Checkin.id == uuid.UUID(str(result["checkin_id"])))
        )
    return list(proven or [])


def flags_of(api: Api, result: dict[str, object]) -> list[str]:
    with Session(api.engine) as db:
        flags = db.scalar(
            select(Checkin.flags).where(Checkin.id == uuid.UUID(str(result["checkin_id"])))
        )
    return list(flags or [])
