"""A proof for every room signal, the tiers' rules and the score (token-spec v3, ADR 0015)."""

import os

import pytest

from attendanz.crypto.token import derive_token, window_at
from tests.integration.conftest import STUDENT, STUDENT2, Api, Course, LiveSession, start_session
from tests.integration.test_checkins import flags_of, proven_of
from tests.phone import FakePhone


@pytest.fixture
def ada(api: Api) -> tuple[dict[str, str], FakePhone]:
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    return headers, phone


def now_window(api: Api) -> int:
    return window_at(api.clock.now())


@pytest.mark.parametrize(
    ("signals", "score", "status"),
    [
        (("ble",), 100, "accepted"),
        (("audio",), 100, "accepted"),
        (("audio", "ble"), 100, "accepted"),
        (("ble", "qr"), 100, "accepted"),
        (("qr",), 60, "pending_review"),  # a photo of the code can be forwarded
    ],
)
def test_lecture_scores_by_proven_signal(
    api: Api,
    session: LiveSession,
    ada: tuple[dict[str, str], FakePhone],
    signals: tuple[str, ...],
    score: int,
    status: str,
) -> None:
    headers, phone = ada
    [res] = api.checkin(
        headers, phone.checkin(session=session, window=now_window(api), signals=signals)
    )
    assert (res["score"], res["status"]) == (score, status)
    assert flags_of(api, res) == []
    assert proven_of(api, res) == sorted(signals)


def test_qr_only_offline_scores_40(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    item = phone.checkin(session=session, window=w, signals=("qr",), queued=True)
    api.clock.advance(seconds=600)
    [res] = api.checkin(headers, item)
    assert (res["score"], res["status"], res["offline"]) == (40, "pending_review", True)


def test_each_signal_needs_its_own_token(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    """Hearing the Bluetooth advert does not give the sound or QR token."""
    headers, phone = ada
    w = now_window(api)
    ble = derive_token(session.secret, session.id, w)
    [res] = api.checkin(
        headers,
        phone.checkin(
            session=session,
            window=w,
            signals=("audio", "ble", "qr"),
            tokens={"audio": ble[:6], "qr": ble},
        ),
    )
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["token_mismatch"]
    assert proven_of(api, res) == ["ble"]


def test_proofs_may_be_heard_in_different_windows(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    item = phone.checkin(
        session=session, window=w, signals=("audio", "ble"), windows={"ble": w - 1}
    )
    [res] = api.checkin(headers, item)
    assert res["status"] == "accepted"
    assert proven_of(api, res) == ["audio", "ble"]


def test_a_stale_extra_proof_sends_to_review(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    w = now_window(api)
    api.clock.advance(seconds=60)
    item = phone.checkin(
        session=session, window=w + 4, signals=("audio", "ble"), windows={"audio": w}
    )
    [res] = api.checkin(headers, item)
    assert res["status"] == "pending_review"
    assert flags_of(api, res) == ["stale_token"]
    assert proven_of(api, res) == ["ble"]


def test_test_tier_needs_bluetooth_and_sound(
    api: Api, course: Course, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    session = start_session(api, course, tier="test")
    w = now_window(api)
    [both] = api.checkin(
        headers, phone.checkin(session=session, window=w, signals=("audio", "ble"))
    )
    assert (both["status"], both["score"]) == ("accepted", 100)

    other = api.sign_in(STUDENT2)
    other_phone = FakePhone()
    api.bind(other, other_phone)
    [one] = api.checkin(
        other, other_phone.checkin(session=session, window=w, signals=("ble", "qr"))
    )
    assert one["status"] == "pending_review"
    assert flags_of(api, one) == ["missing_required_signal"]


def test_test_tier_counts_only_proven_signals(
    api: Api, course: Course, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    session = start_session(api, course, tier="test")
    item = phone.checkin(
        session=session,
        window=now_window(api),
        signals=("audio", "ble"),
        tokens={"audio": os.urandom(6)},
    )
    [res] = api.checkin(headers, item)
    assert flags_of(api, res) == ["token_mismatch", "missing_required_signal"]


def test_tutorial_behaves_like_lecture_until_phase_4(
    api: Api, course: Course, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    session = start_session(api, course, tier="tutorial")
    [res] = api.checkin(headers, phone.checkin(session=session, window=now_window(api)))
    assert res["status"] == "accepted"


def test_gps_is_claimed_but_never_proven(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone]
) -> None:
    headers, phone = ada
    [res] = api.checkin(
        headers,
        phone.checkin(session=session, window=now_window(api), gps="6.5244000,3.3792000,25"),
    )
    assert res["status"] == "accepted"
    assert proven_of(api, res) == ["ble"]


@pytest.mark.parametrize(
    "change",
    [
        lambda i: i.update(proofs=[]),
        lambda i: i.update(proofs=list(reversed(i["proofs"]))),  # not sorted
        lambda i: i["proofs"].append(dict(i["proofs"][-1])),  # twice the same signal
        lambda i: i["proofs"][0].update(signal="gps"),
        lambda i: i["proofs"][0].update(token="AAAAAAAAAAAAAA=="),  # 10 bytes for sound
        lambda i: i.update(signals=["ble"]),  # v2 field
        lambda i: i.update(window=1, token="AAAAAAAAAAAAAA=="),  # v2 fields
    ],
)
def test_malformed_proofs_rejected(
    api: Api, session: LiveSession, ada: tuple[dict[str, str], FakePhone], change: object
) -> None:
    headers, phone = ada
    item = phone.checkin(session=session, window=now_window(api), signals=("audio", "ble"))
    change(item)  # type: ignore[operator]
    [res] = api.checkin(headers, item)
    assert (res["status"], res["reason"]) == ("rejected", "malformed")
