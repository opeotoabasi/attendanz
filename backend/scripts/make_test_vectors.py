"""Writes docs/test-vectors/checkin-v3.json: known inputs and outputs for the tokens,
Bluetooth advert, sound frame, QR text and signed check-in formats (docs/token-spec.md).

The backend tests and the Android tests must both reproduce these exactly.
Regenerate only when the spec changes:  uv run python scripts/make_test_vectors.py
"""

import base64
import hashlib
import json
import uuid
from dataclasses import replace
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.crypto.advert import ADVERT_VERSION, encode_advert, recover_window
from attendanz.crypto.signature import Proof, SignedFields, canonical_message
from attendanz.crypto.token import WINDOW_SECONDS, derive_token
from attendanz.selfies import GESTURES, gesture_for, tutorial_sampled

OUT = Path(__file__).resolve().parents[2] / "docs" / "test-vectors" / "checkin-v3.json"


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
        tokens.append(
            {
                "unix_time": t,
                "window": w,
                "token_hex": tok.hex(),
                "token_b64": b64(tok),
                "audio_token_hex": derive_token(secret, session_id, w, "audio").hex(),
                "qr_token_hex": derive_token(secret, session_id, w, "qr").hex(),
            }
        )

    window = 1_764_752_400 // WINDOW_SECONDS
    token = derive_token(secret, session_id, window)
    short_id = 0x1A2B3C4D
    advert = encode_advert(short_id, window, token)
    audio_token = derive_token(secret, session_id, window + 1, "audio")
    # Sound frame (token-spec section 4): version 1, short id, window low 16 bits, token.
    sound_frame = (
        bytes([1])
        + short_id.to_bytes(4, "big")
        + ((window + 1) % 65536).to_bytes(2, "big")
        + audio_token
    )
    qr_token = derive_token(secret, session_id, window, "qr")
    qr_text = f"ATZ1:{short_id:08x}:{window}:" + base64.urlsafe_b64encode(qr_token).decode(
        "ascii"
    ).rstrip("=")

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
        proofs=(Proof("audio", window + 1, audio_token), Proof("ble", window, token)),
        device_id=uuid.UUID("9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3"),
        client_timestamp_ms=1_764_752_415_250,
        gps="6.5244000,3.3792000,25",
        queued=False,
        nonce=bytes(range(16)),
    )
    message = canonical_message(fields)
    signature = key.sign(message, ec.ECDSA(hashes.SHA256()))

    # A check-in with a selfie: its hash is the last signed line (section 6).
    photo = b"\xff\xd8\xff\xe0 TEST ONLY, not a real picture \xff\xd9"
    with_selfie = replace(fields, selfie_sha256=hashlib.sha256(photo).hexdigest())

    # Which check-ins of a Tutorial need a selfie, and which gesture (section 8).
    students = [uuid.UUID(f"00000000-0000-4000-8000-{n:012d}") for n in range(1, 9)]
    photos = [
        {
            "short_id_hex": f"{short_id:08x}",
            "user_id": str(student),
            "tutorial_sampled": tutorial_sampled(short_id, student),
            "gesture": gesture_for(short_id, student),
        }
        for student in students
    ]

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
        "sound_frame": {
            "short_id_hex": f"{short_id:08x}",
            "window": window + 1,
            "window_low": (window + 1) % 65536,
            "audio_token_hex": audio_token.hex(),
            "frame_hex": sound_frame.hex(),
        },
        "qr": {"window": window, "qr_token_hex": qr_token.hex(), "text": qr_text},
        "checkin": {
            "json": {
                "short_id": f"{fields.short_id:08x}",
                "proofs": [
                    {"signal": p.signal, "window": p.window, "token": b64(p.token)}
                    for p in fields.proofs
                ],
                "device_id": str(fields.device_id),
                "client_timestamp": fields.client_timestamp_ms,
                "gps": fields.gps,
                "queued": fields.queued,
                "nonce": b64(fields.nonce),
                "signature": b64(signature),
            },
            "canonical_message": message.decode("utf-8"),
            "test_private_key_scalar_hex": f"{scalar:064x}",
            "public_key_spki_b64": b64(spki),
        },
        "selfie": {
            "jpeg_b64": b64(photo),
            "sha256_hex": with_selfie.selfie_sha256,
            "canonical_message": canonical_message(with_selfie).decode("utf-8"),
            "gestures": list(GESTURES),
            "choices": photos,
        },
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, indent=2) + "\n")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
