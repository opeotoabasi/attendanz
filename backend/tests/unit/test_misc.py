"""Identity parsing, scoring stub, secret box, settings and payload validation."""

import base64
import os
import uuid
from typing import Any

import pytest
from cryptography.exceptions import InvalidTag
from pydantic import ValidationError

from attendanz.checkins.schemas import CheckinIn
from attendanz.config import Settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.identity import UnrecognisedEmail, classify_email
from attendanz.models import CheckinStatus, Tier
from attendanz.scoring import Flag, ScoreInput, decide, tier_flags
from tests.conftest import make_settings

# --- identity ------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("email", "matric", "name"),
    [
        ("o.okon.eeg2025045@student.oauife.edu.ng", "EEG/2025/045", "Okon"),
        ("  O.Okon.EEG2025045@Student.OAUIFE.edu.ng ", "EEG/2025/045", "Okon"),
        ("okon.eeg2025045@student.oauife.edu.ng", "EEG/2025/045", "Okon"),
        ("okoneeg2025045@student.oauife.edu.ng", "EEG/2025/045", "Okon"),  # no separator
        ("a.b-c.d.csc2019123@student.oauife.edu.ng", "CSC/2019/123", None),  # no 2+ letter word
        ("eeg2025045@student.oauife.edu.ng", "EEG/2025/045", None),  # no name part
        ("o.okon.eeg20251234@student.oauife.edu.ng", "EEG/2025/1234", "Okon"),
    ],
)
def test_student_email_gives_matric_and_name(email: str, matric: str, name: str | None) -> None:
    ident = classify_email(email, make_settings())
    assert ident.kind == "student"
    assert ident.email == email.strip().lower()
    assert ident.matric_no == matric
    assert ident.name_hint == name


def test_staff_email() -> None:
    ident = classify_email("b.okafor@staff.example.edu.ng", make_settings())
    assert ident.kind == "staff"
    assert ident.matric_no is None


def test_no_staff_accounts_by_default() -> None:
    with pytest.raises(UnrecognisedEmail):
        classify_email("b.okafor@oauife.edu.ng", Settings(_env_file=None))


@pytest.mark.parametrize(
    "email",
    [
        "someone@gmail.com",
        "o.okon@student.oauife.edu.ng",  # no matric number
        "o.okon.ee2025045@student.oauife.edu.ng",  # department code must be 3 letters
        "o.okon.eeg202504@student.oauife.edu.ng",  # serial too short
        "o.okon.eeg2025045@students.oauife.edu.ng",  # wrong domain
        "o.okon.eeg2025045@student.oauife.edu.ng.evil.com",
        "not-an-email",
        "a@b@staff.example.edu.ng",
    ],
)
def test_unrecognised_emails(email: str) -> None:
    with pytest.raises(UnrecognisedEmail):
        classify_email(email, make_settings())


def test_pattern_with_single_matric_group_still_works() -> None:
    s = make_settings().model_copy(
        update={"student_email_pattern": r"^[a-z.]*?(?P<matric>\d{8})@uni\.edu$"}
    )
    assert classify_email("ada.20210512@uni.edu", s).matric_no == "20210512"


def test_pattern_without_matric_groups_is_refused() -> None:
    s = make_settings().model_copy(update={"student_email_pattern": r"^(?P<x>\d+)@uni\.edu$"})
    with pytest.raises(ValueError, match="matric"):
        classify_email("1@uni.edu", s)


def test_staff_domains_from_env_string(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("ATTENDANZ_STAFF_EMAIL_DOMAINS", "Staff.Uni.edu.ng, lecturers.uni.edu.ng")
    s = Settings(_env_file=None)
    assert s.staff_email_domains == ["staff.uni.edu.ng", "lecturers.uni.edu.ng"]


# --- scoring -------------------------------------------------------------------------------


def test_clean_online_ble_is_accepted() -> None:
    assert decide(ScoreInput(proven=["ble"], offline=False, flags=[])) == (
        100,
        CheckinStatus.ACCEPTED,
    )


def test_offline_scores_lower_but_is_accepted() -> None:
    score, status = decide(ScoreInput(proven=["ble"], offline=True, flags=[]))
    assert score == 80
    assert status is CheckinStatus.ACCEPTED


def test_any_flag_goes_to_review_never_rejected() -> None:
    score, status = decide(ScoreInput(proven=["ble"], offline=False, flags=[Flag.STALE_TOKEN]))
    assert status is CheckinStatus.PENDING_REVIEW
    assert 0 <= score < 100


@pytest.mark.parametrize(
    ("proven", "offline", "score", "status"),
    [
        (["audio"], False, 100, CheckinStatus.ACCEPTED),
        (["qr"], False, 60, CheckinStatus.PENDING_REVIEW),
        (["qr"], True, 40, CheckinStatus.PENDING_REVIEW),
        (["ble", "qr"], True, 80, CheckinStatus.ACCEPTED),
        ([], False, 0, CheckinStatus.PENDING_REVIEW),
    ],
)
def test_score_table_of_adr_0015(
    proven: list[str], offline: bool, score: int, status: CheckinStatus
) -> None:
    assert decide(ScoreInput(proven=proven, offline=offline, flags=[])) == (score, status)


@pytest.mark.parametrize(
    ("tier", "proven", "flags"),
    [
        (Tier.LECTURE, [], ["no_room_signal"]),
        (Tier.LECTURE, ["qr"], []),
        (Tier.TUTORIAL, ["ble"], []),
        (Tier.TEST, ["ble"], ["missing_required_signal"]),
        (Tier.TEST, ["ble", "qr"], ["missing_required_signal"]),
        (Tier.TEST, ["audio", "ble"], []),
        (Tier.TEST, [], ["no_room_signal"]),
    ],
)
def test_tier_rules(tier: Tier, proven: list[str], flags: list[str]) -> None:
    assert tier_flags(tier, proven) == flags


def test_score_never_negative() -> None:
    score, status = decide(ScoreInput(proven=[], offline=True, flags=["a", "b", "c", "d"]))
    assert score == 0
    assert status is CheckinStatus.PENDING_REVIEW


# --- secret box ----------------------------------------------------------------------------


def test_secretbox_roundtrip_and_binding() -> None:
    box = SecretBox(os.urandom(32))
    sid = uuid.uuid4()
    sealed = box.seal(b"s" * 32, sid.bytes)
    assert box.open(sealed, sid.bytes) == b"s" * 32
    assert b"s" * 32 not in sealed
    with pytest.raises(InvalidTag):
        box.open(sealed, uuid.uuid4().bytes)  # copied onto another session
    with pytest.raises(InvalidTag):
        SecretBox(os.urandom(32)).open(sealed, sid.bytes)  # wrong key


# --- settings ------------------------------------------------------------------------------


def _prod(**kw: Any) -> Settings:
    return Settings(_env_file=None, env="production", **kw)


def test_production_requires_real_secrets() -> None:
    key = base64.b64encode(os.urandom(32)).decode()
    with pytest.raises(ValidationError, match="jwt_secret"):
        _prod(session_secret_key=key)
    with pytest.raises(ValidationError, match="at least 32"):
        _prod(jwt_secret="short", session_secret_key=key)
    with pytest.raises(ValidationError, match="session_secret_key must be set"):
        _prod(jwt_secret="x" * 40)
    assert _prod(jwt_secret="x" * 40, session_secret_key=key).env == "production"


def test_session_key_must_be_32_bytes() -> None:
    with pytest.raises(ValidationError, match="32 bytes"):
        Settings(_env_file=None, session_secret_key="c2hvcnQ=")


# --- payload validation --------------------------------------------------------------------


def _payload(**over: Any) -> dict[str, Any]:
    base: dict[str, Any] = {
        "short_id": "0a2b3c4d",
        "proofs": [
            {"signal": "audio", "window": 1, "token": base64.b64encode(bytes(6)).decode()},
            {"signal": "ble", "window": 1, "token": base64.b64encode(bytes(10)).decode()},
        ],
        "device_id": str(uuid.uuid4()),
        "client_timestamp": 15_000,
        "queued": False,
        "nonce": base64.b64encode(bytes(16)).decode(),
        "signature": base64.b64encode(bytes(70)).decode(),
    }
    base.update(over)
    return base


def _ble(**over: Any) -> list[dict[str, Any]]:
    proof: dict[str, Any] = {
        "signal": "ble",
        "window": 1,
        "token": base64.b64encode(bytes(10)).decode(),
    }
    proof.update(over)
    return [proof]


def test_payload_valid() -> None:
    item = CheckinIn.model_validate(_payload(gps="6.5,3.3,10"))
    assert item.signed_fields().signals == {"audio", "ble", "gps"}


@pytest.mark.parametrize(
    "over",
    [
        {"proofs": _ble(token=base64.b64encode(bytes(9)).decode())},
        {"proofs": _ble(token="not base64!")},
        {"proofs": _ble(signal="wifi")},
        {"proofs": _ble(signal="gps")},
        {"proofs": _ble(window=-1)},
        {"proofs": _ble(extra=1)},
        {"proofs": _ble() * 2},
        {"proofs": []},
        {"proofs": _ble() * 4},
        {"nonce": base64.b64encode(bytes(8)).decode()},
        {"gps": "lagos"},
        {"short_id": "0A2B3C4D"},  # must be lowercase, as signed
        {"short_id": "a2b3c4d"},
        {"session_id": str(uuid.uuid4())},  # v1 field, no longer accepted
        {"signals": ["ble"]},  # v2 field, no longer accepted
        {"window": 1},  # v2 field, no longer accepted
        {"extra": "field"},
        {"signature": base64.b64encode(bytes(200)).decode()},
    ],
)
def test_payload_invalid(over: dict[str, Any]) -> None:
    with pytest.raises(ValidationError):
        CheckinIn.model_validate(_payload(**over))
