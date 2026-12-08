"""Check-in signature (docs/token-spec.md, section 6).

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

from attendanz.crypto.token import SIGNAL_TOKEN_BYTES

HEADER = "attendanz-checkin-v3"


class InvalidPublicKey(ValueError):
    pass


@dataclass(frozen=True)
class Proof:
    """One room signal the phone heard: its token for the window it heard it in."""

    signal: str  # "audio", "ble" or "qr"
    window: int
    token: bytes


@dataclass(frozen=True)
class SignedFields:
    short_id: int  # the session's 32-bit short id, as carried in the advert and sound frame
    proofs: tuple[Proof, ...]  # sorted by signal, at most one per signal
    device_id: uuid.UUID
    client_timestamp_ms: int
    gps: str | None
    queued: bool
    nonce: bytes
    # SHA-256 (hex) of the selfie sent with the check-in, so it cannot be swapped or added
    # later. None when there is no selfie: the line is then left out.
    selfie_sha256: str | None = None

    @property
    def signals(self) -> frozenset[str]:
        """The signals the phone claims: one per proof, plus gps when given."""
        names = {p.signal for p in self.proofs}
        return frozenset(names | {"gps"}) if self.gps is not None else frozenset(names)


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def check_proofs(proofs: tuple[Proof, ...]) -> None:
    """Raises ValueError unless the proofs are 1-3, known, sorted, unique and well sized."""
    if not proofs:
        raise ValueError("at least one proof is needed")
    names = [p.signal for p in proofs]
    if names != sorted(set(names)):
        raise ValueError("proofs must be sorted by signal, one per signal")
    for p in proofs:
        if p.signal not in SIGNAL_TOKEN_BYTES:
            raise ValueError(f"unknown signal: {p.signal!r}")
        if len(p.token) != SIGNAL_TOKEN_BYTES[p.signal]:
            raise ValueError(f"{p.signal} token must be {SIGNAL_TOKEN_BYTES[p.signal]} bytes")
        if not 0 <= p.window < 2**63:
            raise ValueError("window out of range")


def canonical_message(f: SignedFields) -> bytes:
    check_proofs(f.proofs)
    if not 0 <= f.short_id < 2**32:
        raise ValueError("short_id must fit in 32 bits")
    lines = [
        HEADER,
        f"short_id={f.short_id:08x}",
        *(f"proof={p.signal},{p.window},{b64(p.token)}" for p in f.proofs),
        f"device_id={f.device_id}",
        f"client_timestamp={f.client_timestamp_ms}",
        f"gps={f.gps or ''}",
        f"queued={int(f.queued)}",
        f"nonce={b64(f.nonce)}",
    ]
    if f.selfie_sha256 is not None:
        lines.append(f"selfie={f.selfie_sha256}")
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
