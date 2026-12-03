"""A software stand-in for the student's phone: holds an ECDSA P-256 key (as the Android
Keystore would) and builds signed check-ins exactly as docs/token-spec.md describes.

It proves the server logic, not the hardware: real Keystore and BiometricPrompt behaviour is
only tested on real phones in Phase 2.
"""

import base64
import os
import uuid
from typing import Any, Protocol

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.crypto.signature import SignedFields, canonical_message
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
        gps: str | None = None,
        queued: bool = False,
        nonce: bytes | None = None,
        device_id: uuid.UUID | None = None,
        token: bytes | None = None,
        sign_with: ec.EllipticCurvePrivateKey | None = None,
    ) -> dict[str, Any]:
        """A signed check-in for `session` as heard in `window`. Keyword overrides build
        deliberately wrong check-ins (wrong secret, short id, token, key...)."""
        device = device_id or self.device_id
        assert device is not None, "bind the phone first"
        key = secret if secret is not None else session.secret
        fields = SignedFields(
            short_id=short_id if short_id is not None else session.short_id,
            window=window,
            token=token if token is not None else derive_token(key, session.id, window),
            device_id=device,
            client_timestamp_ms=(
                client_timestamp_ms if client_timestamp_ms is not None else window * 15_000 + 3_000
            ),
            signals=frozenset(signals),
            gps=gps,
            queued=queued,
            nonce=nonce if nonce is not None else os.urandom(16),
        )
        sig = (sign_with or self.key).sign(canonical_message(fields), ec.ECDSA(hashes.SHA256()))
        return {
            "short_id": f"{fields.short_id:08x}",
            "window": fields.window,
            "token": b64(fields.token),
            "device_id": str(fields.device_id),
            "client_timestamp": fields.client_timestamp_ms,
            "signals": sorted(fields.signals),
            "gps": fields.gps,
            "queued": fields.queued,
            "nonce": b64(fields.nonce),
            "signature": b64(sig),
        }
