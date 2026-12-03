"""A software stand-in for the student's phone: holds an ECDSA P-256 key (as the Android
Keystore would) and builds signed check-ins exactly as docs/token-spec.md describes.

It proves the server logic, not the hardware: real Keystore and BiometricPrompt behaviour is
only tested on real phones in Phase 2.
"""

import base64
import os
import uuid
from typing import Any

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from attendanz.crypto.signature import SignedFields, canonical_message
from attendanz.crypto.token import derive_token


def b64(b: bytes) -> str:
    return base64.b64encode(b).decode("ascii")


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
        session_id: uuid.UUID,
        secret: bytes,
        window: int,
        client_timestamp_ms: int | None = None,
        signals: tuple[str, ...] = ("ble",),
        gps: str | None = None,
        queued: bool = False,
        nonce: bytes | None = None,
        device_id: uuid.UUID | None = None,
        token: bytes | None = None,
        sign_with: ec.EllipticCurvePrivateKey | None = None,
    ) -> dict[str, Any]:
        device = device_id or self.device_id
        assert device is not None, "bind the phone first"
        fields = SignedFields(
            session_id=session_id,
            window=window,
            token=token if token is not None else derive_token(secret, session_id, window),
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
            "session_id": str(fields.session_id),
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
