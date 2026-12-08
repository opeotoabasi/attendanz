import base64
import binascii
import hashlib
import uuid
from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

from attendanz.crypto.signature import Proof, SignedFields
from attendanz.crypto.token import SIGNAL_TOKEN_BYTES, TOKEN_BYTES
from attendanz.selfies import decode_jpeg

NONCE_BYTES = 16
MAX_SIGNATURE_BYTES = 80  # DER ECDSA P-256 signatures are at most 72 bytes
GPS_PATTERN = r"^-?\d{1,2}\.\d{1,7},-?\d{1,3}\.\d{1,7},\d{1,5}$"


def _b64(expected: int | None = None, maximum: int | None = None) -> AfterValidator:
    def check(value: str) -> str:
        try:
            raw = base64.b64decode(value, validate=True)
        except (binascii.Error, ValueError):
            raise ValueError("must be standard base64") from None
        if expected is not None and len(raw) != expected:
            raise ValueError(f"must decode to {expected} bytes")
        if maximum is not None and not 0 < len(raw) <= maximum:
            raise ValueError(f"must decode to 1..{maximum} bytes")
        return value

    return AfterValidator(check)


def _jpeg(value: str) -> str:
    decode_jpeg(value)
    return value


RoomSignal = Literal["audio", "ble", "qr"]


class ProofIn(BaseModel):
    """One room signal heard: its token for the window it was heard in (token-spec v3)."""

    model_config = ConfigDict(extra="forbid")

    signal: RoomSignal
    window: int = Field(ge=0, lt=2**63)
    token: Annotated[str, _b64(maximum=TOKEN_BYTES)]

    @model_validator(mode="after")
    def _token_size(self) -> "ProofIn":
        size = SIGNAL_TOKEN_BYTES[self.signal]
        if len(base64.b64decode(self.token)) != size:
            raise ValueError(f"a {self.signal} token is {size} bytes")
        return self

    def as_proof(self) -> Proof:
        return Proof(self.signal, self.window, base64.b64decode(self.token))


class CheckinIn(BaseModel):
    """One check-in as sent by the phone. See docs/token-spec.md section 6."""

    model_config = ConfigDict(extra="forbid")

    short_id: str = Field(
        pattern=r"^[0-9a-f]{8}$", description="The session's short id from the signal, 8 hex"
    )
    proofs: list[ProofIn] = Field(min_length=1, max_length=3)
    device_id: uuid.UUID
    client_timestamp: int = Field(ge=0, lt=2**63, description="Unix time in milliseconds")
    gps: str | None = Field(default=None, pattern=GPS_PATTERN)
    queued: bool = Field(description="True if this check-in waited in the offline queue")
    nonce: Annotated[str, _b64(NONCE_BYTES)]
    signature: Annotated[str, _b64(maximum=MAX_SIGNATURE_BYTES)]
    # A JPEG, when the check-in needs one (ADR 0020). Its hash is signed.
    selfie: Annotated[str, AfterValidator(_jpeg)] | None = None

    @model_validator(mode="after")
    def _proofs_in_order(self) -> "CheckinIn":
        names = [p.signal for p in self.proofs]
        if names != sorted(set(names)):
            raise ValueError("proofs must be sorted by signal, one per signal")
        return self

    def short_id_int(self) -> int:
        return int(self.short_id, 16)

    def nonce_bytes(self) -> bytes:
        return base64.b64decode(self.nonce)

    def signature_bytes(self) -> bytes:
        return base64.b64decode(self.signature)

    def selfie_bytes(self) -> bytes | None:
        return None if self.selfie is None else base64.b64decode(self.selfie)

    def newest_window(self) -> int:
        """Names the session (token-spec section 6) and dates an offline check-in."""
        return max(p.window for p in self.proofs)

    def signed_fields(self) -> SignedFields:
        return SignedFields(
            short_id=self.short_id_int(),
            proofs=tuple(p.as_proof() for p in self.proofs),
            device_id=self.device_id,
            client_timestamp_ms=self.client_timestamp,
            gps=self.gps,
            queued=self.queued,
            nonce=self.nonce_bytes(),
            selfie_sha256=(
                None
                if self.selfie is None
                else hashlib.sha256(base64.b64decode(self.selfie)).hexdigest()
            ),
        )


class CheckinResult(BaseModel):
    index: int
    status: Literal["accepted", "pending_review", "rejected"]
    reason: str | None = None
    session_id: uuid.UUID | None = None  # the session the check-in was matched to
    checkin_id: uuid.UUID | None = None
    score: int | None = None
    offline: bool | None = None


class CheckinBatchOut(BaseModel):
    results: list[CheckinResult]
