"""Device binding with key attestation (ADR 0010, 0011): the result becomes trust flags
that follow the phone onto every check-in, sending them to review. Binding never fails
because of attestation."""

import base64

import pytest
from sqlalchemy import text

from attendanz.attestation import TrustFlag
from attendanz.crypto.token import window_at
from tests.attest import TEST_CA, KeyProps
from tests.integration.conftest import LECTURER, STUDENT, STUDENT2, Api, LiveSession
from tests.phone import FakePhone


def test_good_attestation_binds_cleanly(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    out = api.bind(headers, FakePhone())
    assert out["status"] == "active"
    assert out["trust_flags"] == []
    assert out["security_level"] == "tee"


def test_strongbox_reported(api: Api) -> None:
    out = api.bind(api.sign_in(STUDENT), FakePhone(), KeyProps(security_level=2))
    assert out["security_level"] == "strongbox"


def test_no_attestation_still_binds_but_is_flagged(api: Api) -> None:
    out = api.bind(api.sign_in(STUDENT), FakePhone(), attest=False)
    assert out["status"] == "active"
    assert out["trust_flags"] == [TrustFlag.ATTESTATION_MISSING]
    assert out["security_level"] is None


@pytest.mark.parametrize(
    ("props", "flag"),
    [
        (KeyProps(no_auth_required=True, user_auth_type=None), TrustFlag.KEY_NOT_BIOMETRIC),
        (KeyProps(user_auth_type=3), TrustFlag.KEY_NOT_BIOMETRIC),
        (KeyProps(device_locked=False), TrustFlag.INTEGRITY_DOUBTFUL),
        (KeyProps(security_level=0), TrustFlag.ATTESTATION_INVALID),
    ],
)
def test_attestation_problems_become_flags_on_checkins(
    api: Api, session: LiveSession, props: KeyProps, flag: str
) -> None:
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    out = api.bind(headers, phone, props)
    assert out["trust_flags"] == [flag]
    [res] = api.checkin(headers, phone.checkin(session=session, window=_window(api)))
    assert res["status"] == "pending_review"
    with api.engine.connect() as conn:
        flags = conn.execute(
            text("SELECT flags FROM checkins WHERE id = :id"), {"id": res["checkin_id"]}
        ).scalar_one()
    # A key with no fingerprint also needs a selfie as the second factor (ADR 0010, 0020).
    selfie = ["selfie_missing"] if flag == TrustFlag.KEY_NOT_BIOMETRIC else []
    assert flags == [flag, *selfie]


def test_challenge_from_another_student_is_invalid(api: Api) -> None:
    ada, tunde = api.sign_in(STUDENT), api.sign_in(STUDENT2)
    r = api.client.post("/devices/challenge", headers=tunde)
    challenge = base64.b64decode(r.json()["challenge"])
    phone = FakePhone()
    chain = TEST_CA.chain(phone.key.public_key(), KeyProps(challenge=challenge))
    r = api.client.post(
        "/devices", json={"public_key": phone.public_key_b64, "attestation": chain}, headers=ada
    )
    assert r.status_code == 201
    assert r.json()["trust_flags"] == [TrustFlag.ATTESTATION_INVALID]


def test_expired_challenge_is_invalid(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    r = api.client.post("/devices/challenge", headers=headers)
    challenge = base64.b64decode(r.json()["challenge"])
    api.clock.advance(11 * 60)
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    chain = TEST_CA.chain(phone.key.public_key(), KeyProps(challenge=challenge))
    r = api.client.post(
        "/devices", json={"public_key": phone.public_key_b64, "attestation": chain}, headers=headers
    )
    assert r.json()["trust_flags"] == [TrustFlag.ATTESTATION_INVALID]


def test_lecturers_get_no_challenge(api: Api) -> None:
    r = api.client.post("/devices/challenge", headers=api.sign_in(LECTURER))
    assert r.status_code == 403


def test_current_device(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    assert api.client.get("/devices/current", headers=headers).status_code == 404
    first = FakePhone()
    api.bind(headers, first)
    r = api.client.get("/devices/current", headers=headers)
    assert r.json()["device_id"] == str(first.device_id)
    second = FakePhone()
    api.bind(headers, second)
    r = api.client.get("/devices/current", headers=headers)
    assert r.json()["device_id"] == str(second.device_id)
    assert r.json()["status"] == "pending_reverification"


def _window(api: Api) -> int:
    return window_at(api.clock.now())
