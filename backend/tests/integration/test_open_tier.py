"""Open sessions: being in the room is enough (ADR 0024)."""

import base64
import uuid

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.api.devices import open_key_message
from attendanz.crypto.token import window_at
from tests.integration.conftest import STUDENT, Api, Course, start_session
from tests.phone import FakePhone


def _checkin(
    api: Api,
    headers: dict[str, str],
    phone: FakePhone,
    course: Course,
    tier: str,
    signer: FakePhone | None = None,
) -> dict[str, object]:
    session = start_session(api, course, course.assistant, tier)
    item = phone.checkin(
        session=session,
        window=window_at(api.clock.now()),
        sign_with=None if signer is None else signer.key,
    )
    [result] = api.checkin(headers, item)
    return result


def _bind_with_open_key(
    api: Api, headers: dict[str, str], open_key: FakePhone, **kwargs: object
) -> FakePhone:
    phone = FakePhone()
    device = api.bind(headers, phone, **kwargs)  # type: ignore[arg-type]
    _add_open_key(api, headers, phone, open_key, device["device_id"])
    return phone


def _add_open_key(
    api: Api,
    headers: dict[str, str],
    phone: FakePhone,
    open_key: FakePhone,
    device_id: str,
    expect: int = 200,
) -> None:
    message = open_key_message(uuid.UUID(device_id), open_key.public_key_b64)
    signature = phone.key.sign(message, ec.ECDSA(hashes.SHA256()))
    r = api.client.post(
        "/devices/open-key",
        json={
            "device_id": device_id,
            "public_key": open_key.public_key_b64,
            "signature": base64.b64encode(signature).decode(),
        },
        headers=headers,
    )
    assert r.status_code == expect, r.text


def test_the_no_fingerprint_key_counts_in_an_open_session(api: Api, course: Course) -> None:
    headers, open_key = api.sign_in(STUDENT), FakePhone()
    phone = _bind_with_open_key(api, headers, open_key)
    result = _checkin(api, headers, phone, course, "open", signer=open_key)
    assert result["status"] == "accepted"


def test_the_no_fingerprint_key_is_refused_elsewhere(api: Api, course: Course) -> None:
    headers, open_key = api.sign_in(STUDENT), FakePhone()
    phone = _bind_with_open_key(api, headers, open_key)
    result = _checkin(api, headers, phone, course, "lecture", signer=open_key)
    assert (result["status"], result["reason"]) == ("rejected", "bad_signature")


def test_an_open_session_still_takes_the_fingerprint_key(api: Api, course: Course) -> None:
    headers, phone = api.sign_in(STUDENT), FakePhone()
    api.bind(headers, phone)
    assert _checkin(api, headers, phone, course, "open")["status"] == "accepted"


def test_a_phone_with_no_fingerprint_is_accepted_in_open(api: Api, course: Course) -> None:
    headers, phone = api.sign_in(STUDENT), FakePhone()
    api.bind(headers, phone, attest=False)
    assert _checkin(api, headers, phone, course, "open")["status"] == "accepted"


def test_a_phone_with_no_fingerprint_is_still_reviewed_in_a_lecture(
    api: Api, course: Course
) -> None:
    headers, phone = api.sign_in(STUDENT), FakePhone()
    api.bind(headers, phone, attest=False)
    assert _checkin(api, headers, phone, course, "lecture")["status"] == "pending_review"


def test_a_replaced_phone_still_goes_to_review(api: Api, course: Course) -> None:
    headers = api.sign_in(STUDENT)
    api.bind(headers, FakePhone())
    second = FakePhone()
    api.bind(headers, second)
    assert _checkin(api, headers, second, course, "open")["status"] == "pending_review"


def test_the_open_key_is_added_once_and_only_by_that_phone(api: Api, course: Course) -> None:
    headers, phone = api.sign_in(STUDENT), FakePhone()
    device = api.bind(headers, phone)["device_id"]
    _add_open_key(api, headers, FakePhone(), FakePhone(), device, expect=403)
    first = FakePhone()
    _add_open_key(api, headers, phone, first, device)
    _add_open_key(api, headers, phone, first, device)  # the reply was lost: asking again is fine
    _add_open_key(api, headers, phone, FakePhone(), device, expect=409)
