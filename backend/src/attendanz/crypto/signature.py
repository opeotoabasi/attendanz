"""Check-in signature (docs/token-spec.md, section 4).

The phone signs a canonical UTF-8 string with a hardware-backed ECDSA P-256 key
(Android Keystore "SHA256withECDSA", DER signature). The server rebuilds the same string
from the JSON body and verifies it. Anything not in the string is not trusted.
"""

import base64
import uuid
from dataclasses import dataclass

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.serialization import load_der_public_key

HEADER = "attendanz-checkin-v2"
SIGNAL_NAMES = ("audio", "ble", "gps", "qr")


class InvalidPublicKey(ValueError):
    pass


@dataclass(frozen=True)
class SignedFields:
    short_id: int  # the session's 32-bit short id, as carried in the Bluetooth advert
    window: int
    token: bytes
    device_id: uuid.UUID
    client_timestamp_ms: int
    signals: frozenset[str]
    gps: str | None
    queued: bool
    nonce: bytes


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def canonical_message(f: SignedFields) -> bytes:
    unknown = f.signals - set(SIGNAL_NAMES)
    if unknown:
        raise ValueError(f"unknown signals: {sorted(unknown)}")
    if not 0 <= f.short_id < 2**32:
        raise ValueError("short_id must fit in 32 bits")
    lines = [
        HEADER,
        f"short_id={f.short_id:08x}",
        f"window={f.window}",
        f"token={b64(f.token)}",
        f"device_id={f.device_id}",
        f"client_timestamp={f.client_timestamp_ms}",
        f"signals={','.join(sorted(f.signals))}",
        f"gps={f.gps or ''}",
        f"queued={int(f.queued)}",
        f"nonce={b64(f.nonce)}",
    ]
    return "\n".join(lines).encode("utf-8")


def load_device_public_key(spki_der: bytes) -> ec.EllipticCurvePublicKey:
    """Parse an X.509 SubjectPublicKeyInfo (DER) and require ECDSA P-256."""
    try:
        key = load_der_public_key(spki_der)
    except ValueError as exc:
        raise InvalidPublicKey("not a valid DER public key") from exc
    if not isinstance(key, ec.EllipticCurvePublicKey) or not isinstance(key.curve, ec.SECP256R1):
        raise InvalidPublicKey("device key must be ECDSA P-256")
    return key


def verify_signature(spki_der: bytes, message: bytes, signature_der: bytes) -> bool:
    try:
        key = load_device_public_key(spki_der)
        key.verify(signature_der, message, ec.ECDSA(hashes.SHA256()))
    except (InvalidSignature, InvalidPublicKey, ValueError):
        return False
    return True
