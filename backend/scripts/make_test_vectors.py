"""Writes docs/test-vectors/checkin-v2.json: known inputs and outputs for the token,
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

from attendanz.crypto.advert import ADVERT_VERSION, encode_advert, recover_window
from attendanz.crypto.signature import SignedFields, canonical_message
from attendanz.crypto.token import WINDOW_SECONDS, derive_token

OUT = Path(__file__).resolve().parents[2] / "docs" / "test-vectors" / "checkin-v2.json"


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
    advert = encode_advert(short_id, window, token)

    # Rebuilding the full window from its low 16 bits and the phone's own clock estimate.
    recovery = []
    for low, estimate in [
        (window % 65536, window),  # clock right
        (window % 65536, window + 40),  # clock 10 minutes fast
        (window % 65536, window - 5_000),  # clock about 21 hours slow
        (65535, 65536 * 1800 + 3),  # just after a wrap: the low bits belong before it
        (2, 65536 * 1800 - 3),  # just before a wrap: the low bits belong after it
        (0, 32768),  # exactly halfway: the smaller window wins
        (5, 0),  # near zero: never negative
    ]:
        recovery.append(
            {"window_low": low, "estimate": estimate, "window": recover_window(low, estimate)}
        )

    scalar = int.from_bytes(hashlib.sha256(b"attendanz TEST ONLY device key").digest(), "big")
    key = ec.derive_private_key(scalar, ec.SECP256R1())
    spki = key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    fields = SignedFields(
        short_id=short_id,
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
            "version": ADVERT_VERSION,
            "short_id_hex": f"{short_id:08x}",
            "window": window,
            "window_low": window % 65536,
            "payload_hex": advert.hex(),
            "manufacturer_id": 0xFFFF,
        },
        "window_recovery": recovery,
        "checkin": {
            "json": {
                "short_id": f"{fields.short_id:08x}",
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
