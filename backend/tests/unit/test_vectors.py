"""The shared test vectors (docs/test-vectors/checkin-v3.json) must match this code.

If this fails after a deliberate spec change, regenerate the file with
`uv run python scripts/make_test_vectors.py` and update the Android tests too.
"""

import base64
import json
import uuid
from pathlib import Path
from typing import Any

import pytest

from attendanz.checkins.schemas import CheckinIn
from attendanz.crypto.advert import decode_advert, encode_advert, recover_window
from attendanz.crypto.signature import canonical_message, verify_signature
from attendanz.crypto.token import derive_token
from attendanz.selfies import GESTURES, gesture_for, tutorial_sampled

VECTORS = Path(__file__).resolve().parents[3] / "docs" / "test-vectors" / "checkin-v3.json"


@pytest.fixture(scope="module")
def v() -> dict[str, Any]:
    data: dict[str, Any] = json.loads(VECTORS.read_text())
    return data


def test_tokens(v: dict[str, Any]) -> None:
    secret = bytes.fromhex(v["session_secret_hex"])
    sid = uuid.UUID(v["session_id"])
    for t in v["tokens"]:
        assert t["window"] == t["unix_time"] // v["window_seconds"]
        assert derive_token(secret, sid, t["window"]).hex() == t["token_hex"]
        assert derive_token(secret, sid, t["window"], "audio").hex() == t["audio_token_hex"]
        assert derive_token(secret, sid, t["window"], "qr").hex() == t["qr_token_hex"]


def test_sound_frame(v: dict[str, Any]) -> None:
    f = v["sound_frame"]
    secret = bytes.fromhex(v["session_secret_hex"])
    token = derive_token(secret, uuid.UUID(v["session_id"]), f["window"], "audio")
    assert token.hex() == f["audio_token_hex"]
    frame = bytes.fromhex(f["frame_hex"])
    assert len(frame) == 13
    assert frame[0] == 1
    assert frame[1:5].hex() == f["short_id_hex"]
    assert int.from_bytes(frame[5:7], "big") == f["window_low"] == f["window"] % 65536
    assert frame[7:] == token


def test_qr_text(v: dict[str, Any]) -> None:
    q = v["qr"]
    secret = bytes.fromhex(v["session_secret_hex"])
    token = derive_token(secret, uuid.UUID(v["session_id"]), q["window"], "qr")
    prefix, short_id, window, tok = q["text"].split(":")
    assert (prefix, short_id, int(window)) == ("ATZ1", v["advert"]["short_id_hex"], q["window"])
    assert base64.urlsafe_b64decode(tok + "=" * (-len(tok) % 4)) == token


def test_advert(v: dict[str, Any]) -> None:
    a = v["advert"]
    secret = bytes.fromhex(v["session_secret_hex"])
    token = derive_token(secret, uuid.UUID(v["session_id"]), a["window"])
    payload = encode_advert(int(a["short_id_hex"], 16), a["window"], token)
    assert payload.hex() == a["payload_hex"]
    assert len(payload) == 17
    decoded = decode_advert(payload)
    assert decoded.window_low == a["window_low"]
    assert decoded.token == token


def test_window_recovery(v: dict[str, Any]) -> None:
    for case in v["window_recovery"]:
        assert recover_window(case["window_low"], case["estimate"]) == case["window"], case


def test_checkin_canonical_message_and_signature(v: dict[str, Any]) -> None:
    c = v["checkin"]
    item = CheckinIn.model_validate(c["json"])
    message = canonical_message(item.signed_fields())
    assert message.decode() == c["canonical_message"]
    spki = base64.b64decode(c["public_key_spki_b64"])
    assert verify_signature(spki, message, item.signature_bytes())


def test_selfie(v: dict[str, Any]) -> None:
    s = v["selfie"]
    item = CheckinIn.model_validate({**v["checkin"]["json"], "selfie": s["jpeg_b64"]})
    fields = item.signed_fields()
    assert fields.selfie_sha256 == s["sha256_hex"]
    message = canonical_message(fields).decode()
    assert message == s["canonical_message"]
    assert message.endswith(f"\nselfie={s['sha256_hex']}")
    assert s["gestures"] == list(GESTURES)
    assert {c["tutorial_sampled"] for c in s["choices"]} == {True, False}
    for c in s["choices"]:
        short_id, user = int(c["short_id_hex"], 16), uuid.UUID(c["user_id"])
        assert tutorial_sampled(short_id, user) is c["tutorial_sampled"]
        assert gesture_for(short_id, user) == c["gesture"]
