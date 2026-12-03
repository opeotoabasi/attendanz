"""The shared test vectors (docs/test-vectors/checkin-v1.json) must match this code.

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
from attendanz.crypto.signature import canonical_message, verify_signature
from attendanz.crypto.token import derive_token

VECTORS = Path(__file__).resolve().parents[3] / "docs" / "test-vectors" / "checkin-v1.json"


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


def test_advert(v: dict[str, Any]) -> None:
    a = v["advert"]
    secret = bytes.fromhex(v["session_secret_hex"])
    token = derive_token(secret, uuid.UUID(v["session_id"]), a["window"])
    expected = bytes([a["version"]]) + bytes.fromhex(a["short_id_hex"]) + token
    assert expected.hex() == a["payload_hex"]
    assert len(expected) == 15


def test_checkin_canonical_message_and_signature(v: dict[str, Any]) -> None:
    c = v["checkin"]
    item = CheckinIn.model_validate(c["json"])
    message = canonical_message(item.signed_fields())
    assert message.decode() == c["canonical_message"]
    spki = base64.b64decode(c["public_key_spki_b64"])
    assert verify_signature(spki, message, item.signature_bytes())
