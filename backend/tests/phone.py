"""A software stand-in for the student's phone: holds an ECDSA P-256 key (as the Android
Keystore would) and builds signed check-ins exactly as docs/token-spec.md describes.

It proves the server logic, not the hardware: real Keystore and BiometricPrompt behaviour is
only tested on real phones in Phase 2.
"""

import base64
import hashlib
import os
import uuid
from typing import Any, Protocol

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.crypto.signature import Proof, SignedFields, canonical_message
from attendanz.crypto.token import derive_token


def b64(b: bytes) -> str:
    return base64.b64encode(b).decode("ascii")


class SessionLike(Protocol):
    @property
    def id(self) -> uuid.UUID: ...
    @property
    def secret(self) -> bytes: ...
    @property
    def short_id(self) -> int: ...


class FakePhone:
    def __init__(self) -> None:
        self.key = ec.generate_private_key(ec.SECP256R1())
        self.device_id: uuid.UUID | None = None

    @property
    def public_key_b64(self) -> str:
        spki = self.key.public_key().public_bytes(
            serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
        )
        return b64(spki)

    def checkin(
        self,
        *,
        session: SessionLike,
        window: int,
        secret: bytes | None = None,
        short_id: int | None = None,
        client_timestamp_ms: int | None = None,
        signals: tuple[str, ...] = ("ble",),
        windows: dict[str, int] | None = None,
        gps: str | None = None,
        queued: bool = False,
        nonce: bytes | None = None,
        device_id: uuid.UUID | None = None,
        token: bytes | None = None,
        tokens: dict[str, bytes] | None = None,
        sign_with: ec.EllipticCurvePrivateKey | None = None,
        selfie: bytes | None = None,
    ) -> dict[str, Any]:
        """A signed check-in for `session` with a proof for each room signal in `signals`,
        heard in `window` (or `windows[signal]`). Keyword overrides build deliberately wrong
        check-ins (wrong secret, short id, token, key...): `token` replaces the Bluetooth
        token, `tokens` any signal's."""
        device = device_id or self.device_id
        assert device is not None, "bind the phone first"
        key = secret if secret is not None else session.secret
        wrong = dict(tokens or {})
        if token is not None:
            wrong["ble"] = token
        proofs = []
        for signal in sorted(signals):
            w = (windows or {}).get(signal, window)
            tok = wrong.get(signal) or derive_token(key, session.id, w, signal)
            proofs.append(Proof(signal, w, tok))
        fields = SignedFields(
            short_id=short_id if short_id is not None else session.short_id,
            proofs=tuple(proofs),
            device_id=device,
            client_timestamp_ms=(
                client_timestamp_ms if client_timestamp_ms is not None else window * 15_000 + 3_000
            ),
            gps=gps,
            queued=queued,
            nonce=nonce if nonce is not None else os.urandom(16),
            selfie_sha256=None if selfie is None else hashlib.sha256(selfie).hexdigest(),
        )
        sig = (sign_with or self.key).sign(canonical_message(fields), ec.ECDSA(hashes.SHA256()))
        body = {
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
            "signature": b64(sig),
        }
        if selfie is not None:
            body["selfie"] = b64(selfie)
        return body


def jpeg(content: bytes = b"a face") -> bytes:
    """Bytes the server takes for a JPEG (it checks the start and end, not the picture)."""
    return b"\xff\xd8\xff\xe0" + content + b"\xff\xd9"
