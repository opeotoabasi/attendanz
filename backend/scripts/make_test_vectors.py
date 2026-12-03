"""Writes docs/test-vectors/checkin-v1.json: known inputs and outputs for the token,
Bluetooth advert and signed check-in formats (docs/token-spec.md).

The backend tests and the Android tests must both reproduce these exactly.
Regenerate only when the spec changes:  uv run python scripts/make_test_vectors.py
"""

import base64
import hashlib
import json
import uuid
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.crypto.signature import SignedFields, canonical_message
from attendanz.crypto.token import WINDOW_SECONDS, derive_token

OUT = Path(__file__).resolve().parents[2] / "docs" / "test-vectors" / "checkin-v1.json"


def b64(b: bytes) -> str:
    return base64.b64encode(b).decode("ascii")


def main() -> None:
    secret = hashlib.sha256(b"attendanz test vector secret").digest()
    session_id = uuid.UUID("0b6f2a1e-3c4d-4e5f-8a9b-0c1d2e3f4a5b")
    times = [0, 14, 15, 1_764_752_400, 1_764_752_414, 1_764_752_415]
    tokens = []
    for t in times:
        w = t // WINDOW_SECONDS
        tok = derive_token(secret, session_id, w)
        tokens.append({"unix_time": t, "window": w, "token_hex": tok.hex(), "token_b64": b64(tok)})

    window = 1_764_752_400 // WINDOW_SECONDS
    token = derive_token(secret, session_id, window)
    short_id = 0x1A2B3C4D
    advert = bytes([0x01]) + short_id.to_bytes(4, "big") + token

    scalar = int.from_bytes(hashlib.sha256(b"attendanz TEST ONLY device key").digest(), "big")
    key = ec.derive_private_key(scalar, ec.SECP256R1())
    spki = key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    fields = SignedFields(
        session_id=session_id,
        window=window,
        token=token,
        device_id=uuid.UUID("9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3"),
        client_timestamp_ms=1_764_752_403_250,
        signals=frozenset({"gps", "ble"}),
        gps="6.5244000,3.3792000,25",
        queued=False,
        nonce=bytes(range(16)),
    )
    message = canonical_message(fields)
    signature = key.sign(message, ec.ECDSA(hashes.SHA256()))

    data = {
        "_comment": "TEST ONLY. The private key below is public and must never be used for "
        "anything real. ECDSA signatures are randomised: implementations must VERIFY the "
        "signature here, not reproduce it byte for byte.",
        "spec": "docs/token-spec.md",
        "window_seconds": WINDOW_SECONDS,
        "session_secret_hex": secret.hex(),
        "session_id": str(session_id),
        "tokens": tokens,
        "advert": {
            "version": 1,
            "short_id_hex": f"{short_id:08x}",
            "window": window,
            "payload_hex": advert.hex(),
        },
        "checkin": {
            "json": {
                "session_id": str(fields.session_id),
                "window": fields.window,
                "token": b64(fields.token),
                "device_id": str(fields.device_id),
                "client_timestamp": fields.client_timestamp_ms,
                "signals": ["ble", "gps"],
                "gps": fields.gps,
                "queued": fields.queued,
                "nonce": b64(fields.nonce),
                "signature": b64(signature),
            },
            "canonical_message": message.decode("utf-8"),
            "test_private_key_scalar_hex": f"{scalar:064x}",
            "public_key_spki_b64": b64(spki),
        },
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, indent=2) + "\n")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
