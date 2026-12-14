"""Binding a student's phone (its hardware-backed public key) to their account.

1. POST /devices/challenge   -> a 10-minute challenge bound to this student
2. The app creates its Keystore key with that challenge and gets an attestation chain.
3. POST /devices             -> public key + chain. The server judges the attestation
                                (ADR 0011) and stores the result as device trust flags.

Binding never fails because of attestation: problems become flags that send the phone's
check-ins to review (never hard-reject on a machine score).
"""

import base64
import binascii
import hashlib
import hmac
import logging
import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz.attestation import ChallengeCheck, issue_challenge, verify_attestation
from attendanz.config import Settings
from attendanz.crypto.signature import InvalidPublicKey, load_device_public_key, verify_signature
from attendanz.demo import is_demo
from attendanz.deps import DB, AppClock, AppSettings, AttestationRoots, Student
from attendanz.models import Device, DeviceStatus

log = logging.getLogger(__name__)
router = APIRouter(prefix="/devices", tags=["devices"])

MAX_CERT_B64 = 8192


def _challenge_key(settings: Settings) -> bytes:
    return hmac.new(
        settings.jwt_secret.get_secret_value().encode(),
        b"attendanz device challenge key",
        hashlib.sha256,
    ).digest()


class ChallengeOut(BaseModel):
    challenge: str  # base64; pass to KeyGenParameterSpec.setAttestationChallenge
    expires_at: datetime


class BindDeviceIn(BaseModel):
    public_key: str = Field(max_length=512, description="SPKI DER, base64")
    attestation: list[str] | None = Field(
        default=None,
        max_length=10,
        description="Key attestation certificate chain, leaf first, base64 DER",
    )
    open_public_key: str | None = Field(
        default=None, max_length=512, description="The key for Open sessions, SPKI DER base64"
    )


class OpenKeyIn(BaseModel):
    """Adds the no-fingerprint key to a phone bound before it existed (ADR 0024)."""

    device_id: uuid.UUID
    public_key: str = Field(max_length=512, description="SPKI DER, base64")
    signature: str = Field(
        max_length=160, description="The phone's check-in key over open_key_message, base64"
    )


def open_key_message(device_id: uuid.UUID, public_key_b64: str) -> bytes:
    return f"attendanz-open-key-v1\n{device_id}\n{public_key_b64}".encode()


def _load_key(b64: str) -> bytes:
    try:
        spki = base64.b64decode(b64, validate=True)
        load_device_public_key(spki)
    except (binascii.Error, ValueError, InvalidPublicKey):
        raise HTTPException(
            status.HTTP_400_BAD_REQUEST, "public_key must be an ECDSA P-256 key (SPKI DER, base64)"
        ) from None
    return spki


class DeviceOut(BaseModel):
    device_id: uuid.UUID
    status: DeviceStatus
    # Each flag sends this phone's check-ins to review (docs/token-spec.md section 5).
    trust_flags: list[str]
    security_level: str | None
    has_open_key: bool


def _out(d: Device) -> DeviceOut:
    return DeviceOut(
        device_id=d.id,
        status=d.status,
        trust_flags=d.trust_flags,
        security_level=d.security_level,
        has_open_key=d.open_public_key is not None,
    )


@router.post("/challenge")
def device_challenge(user: Student, clock: AppClock, settings: AppSettings) -> ChallengeOut:
    challenge, expires = issue_challenge(_challenge_key(settings), user.id, clock.now())
    return ChallengeOut(
        challenge=base64.b64encode(challenge).decode("ascii"),
        expires_at=datetime.fromtimestamp(expires, UTC),
    )


@router.post("", status_code=status.HTTP_201_CREATED)
def bind_device(
    body: BindDeviceIn,
    user: Student,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
    roots: AttestationRoots,
) -> DeviceOut:
    spki = _load_key(body.public_key)
    open_spki = None if body.open_public_key is None else _load_key(body.open_public_key)
    if body.attestation and any(len(c) > MAX_CERT_B64 for c in body.attestation):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "attestation certificate too large")

    now = clock.now()
    result = verify_attestation(
        body.attestation,
        spki,
        roots=roots,
        now=now,
        challenge_ok=ChallengeCheck(_challenge_key(settings), user.id, now),
    )

    current = db.scalar(
        select(Device)
        .where(Device.user_id == user.id, Device.status != DeviceStatus.REVOKED)
        .with_for_update()
    )
    if current is None:
        new_status = DeviceStatus.ACTIVE  # first phone
    else:
        # A new phone, or a key wiped by a biometric change: the old binding ends and the
        # new one needs re-verification (ADR 0005).
        current.status = DeviceStatus.REVOKED
        current.revoked_at = now
        db.flush()
        # The demo takes no selfies, so a new phone there is simply trusted.
        new_status = DeviceStatus.ACTIVE if is_demo(user) else DeviceStatus.PENDING_REVERIFICATION

    device = Device(
        user_id=user.id,
        public_key=spki,
        open_public_key=open_spki,
        attestation=body.attestation,
        trust_flags=result.flags,
        security_level=result.security_level.value if result.security_level else None,
        status=new_status,
    )
    db.add(device)
    db.commit()
    log.info(
        "device bound user_id=%s device=%s status=%s level=%s flags=%s reason=%s",
        user.id,
        device.id,
        new_status.value,
        device.security_level or "-",
        ",".join(result.flags) or "-",
        result.reason or "-",
    )
    return _out(device)


@router.post("/open-key")
def add_open_key(body: OpenKeyIn, user: Student, db: DB) -> DeviceOut:
    """Only the bound phone itself can add it (signed with its check-in key), and only once."""
    device = db.scalar(select(Device).where(Device.id == body.device_id).with_for_update())
    if device is None or device.user_id != user.id or device.status is DeviceStatus.REVOKED:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such phone")
    spki = _load_key(body.public_key)
    try:
        signature = base64.b64decode(body.signature, validate=True)
    except binascii.Error:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "signature must be base64") from None
    message = open_key_message(device.id, body.public_key)
    if not verify_signature(device.public_key, message, signature):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "not signed by this phone")
    if device.open_public_key is not None and device.open_public_key != spki:
        raise HTTPException(status.HTTP_409_CONFLICT, "this phone already has that key")
    device.open_public_key = spki
    db.commit()
    log.info("open key added user_id=%s device=%s", user.id, device.id)
    return _out(device)


@router.get("/current")
def current_device(user: Student, db: DB) -> DeviceOut:
    """The student's bound phone. The app compares it with its own device id to notice
    that another phone has taken over the binding."""
    device = db.scalar(
        select(Device).where(Device.user_id == user.id, Device.status != DeviceStatus.REVOKED)
    )
    if device is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no phone bound")
    return _out(device)
