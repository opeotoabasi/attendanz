"""Binding a student's phone (its hardware-backed public key) to their account."""

import base64
import binascii
import logging
import uuid

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz.crypto.signature import InvalidPublicKey, load_device_public_key
from attendanz.deps import DB, AppClock, Student
from attendanz.models import Device, DeviceStatus

log = logging.getLogger(__name__)
router = APIRouter(prefix="/devices", tags=["devices"])


class BindDeviceIn(BaseModel):
    public_key: str = Field(max_length=512, description="SPKI DER, base64")
    # Android key attestation certificate chain (base64 DER). Stored, verified in Phase 2.
    attestation: list[str] | None = Field(default=None, max_length=10)


class DeviceOut(BaseModel):
    device_id: uuid.UUID
    status: DeviceStatus


@router.post("", status_code=status.HTTP_201_CREATED)
def bind_device(body: BindDeviceIn, user: Student, db: DB, clock: AppClock) -> DeviceOut:
    try:
        spki = base64.b64decode(body.public_key, validate=True)
        load_device_public_key(spki)
    except (binascii.Error, ValueError, InvalidPublicKey):
        raise HTTPException(
            status.HTTP_400_BAD_REQUEST, "public_key must be an ECDSA P-256 key (SPKI DER, base64)"
        ) from None
    if body.attestation and any(len(c) > 8192 for c in body.attestation):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "attestation certificate too large")

    now = clock.now()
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
        user_id=user.id, public_key=spki, attestation=body.attestation, status=new_status
    )
    db.add(device)
    db.commit()
    log.info("device bound user_id=%s device=%s status=%s", user.id, device.id, new_status.value)
    return DeviceOut(device_id=device.id, status=device.status)
