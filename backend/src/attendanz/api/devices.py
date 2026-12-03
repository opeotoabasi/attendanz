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
from attendanz.crypto.signature import InvalidPublicKey, load_device_public_key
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


class DeviceOut(BaseModel):
    device_id: uuid.UUID
    status: DeviceStatus
    # Each flag sends this phone's check-ins to review (docs/token-spec.md section 5).
    trust_flags: list[str]
    security_level: str | None


def _out(d: Device) -> DeviceOut:
    return DeviceOut(
        device_id=d.id, status=d.status, trust_flags=d.trust_flags, security_level=d.security_level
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
    try:
        spki = base64.b64decode(body.public_key, validate=True)
        load_device_public_key(spki)
    except (binascii.Error, ValueError, InvalidPublicKey):
        raise HTTPException(
            status.HTTP_400_BAD_REQUEST, "public_key must be an ECDSA P-256 key (SPKI DER, base64)"
        ) from None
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
        new_status = DeviceStatus.PENDING_REVERIFICATION

    device = Device(
        user_id=user.id,
        public_key=spki,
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
