import base64
import binascii
import uuid
from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

from attendanz.crypto.signature import SignedFields
from attendanz.crypto.token import TOKEN_BYTES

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


# Must equal crypto.signature.SIGNAL_NAMES (checked by a unit test).
Signal = Literal["audio", "ble", "gps", "qr"]


class CheckinIn(BaseModel):
    """One check-in as sent by the phone. See docs/token-spec.md section 4."""

    model_config = ConfigDict(extra="forbid")

    short_id: str = Field(
        pattern=r"^[0-9a-f]{8}$", description="The session's short id from the advert, 8 hex"
    )
    window: int = Field(ge=0, lt=2**63)
    token: Annotated[str, _b64(TOKEN_BYTES)]
    device_id: uuid.UUID
    client_timestamp: int = Field(ge=0, lt=2**63, description="Unix time in milliseconds")
    signals: list[Signal] = Field(max_length=4)
    gps: str | None = Field(default=None, pattern=GPS_PATTERN)
    queued: bool = Field(description="True if this check-in waited in the offline queue")
    nonce: Annotated[str, _b64(NONCE_BYTES)]
    signature: Annotated[str, _b64(maximum=MAX_SIGNATURE_BYTES)]

    @model_validator(mode="after")
    def _gps_matches_signal(self) -> "CheckinIn":
        if len(set(self.signals)) != len(self.signals):
            raise ValueError("signals must not repeat")
        if ("gps" in self.signals) != (self.gps is not None):
            raise ValueError("gps must be given exactly when 'gps' is in signals")
        return self

    def short_id_int(self) -> int:
        return int(self.short_id, 16)

    def token_bytes(self) -> bytes:
        return base64.b64decode(self.token)

    def nonce_bytes(self) -> bytes:
        return base64.b64decode(self.nonce)

    def signature_bytes(self) -> bytes:
        return base64.b64decode(self.signature)

    def signed_fields(self) -> SignedFields:
        return SignedFields(
            short_id=self.short_id_int(),
            window=self.window,
            token=self.token_bytes(),
            device_id=self.device_id,
            client_timestamp_ms=self.client_timestamp,
            signals=frozenset(self.signals),
            gps=self.gps,
            queued=self.queued,
            nonce=self.nonce_bytes(),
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
