"""Photos of students: when a check-in needs a selfie, and how photos are stored (ADR 0020).

There is no automatic face matching: a person looks (the class rep or an assistant). The
phone works out the same "is a selfie needed" and "which gesture" answers on its own, so a
check-in works with no internet (token-spec section 8).
"""

import base64
import binascii
import hashlib
import uuid

from attendanz.models import ClassSession, Device, DeviceStatus, Tier
from attendanz.scoring import Flag

MAX_PHOTO_BYTES = 200_000
TUTORIAL_SAMPLE_ONE_IN = 5

# The app asks for one of these and the reviewer is told which. Order matters: it is part
# of the token spec.
GESTURES = ("two_fingers", "thumbs_up", "open_palm", "touch_ear", "touch_nose")


def _number(text: str) -> int:
    return int.from_bytes(hashlib.sha256(text.encode()).digest()[:4], "big")


def tutorial_sampled(short_id: int, user_id: uuid.UUID) -> bool:
    """Whether this student is one of the fifth asked for a selfie in this Tutorial."""
    return _number(f"attendanz-sample|{short_id:08x}|{user_id}") % TUTORIAL_SAMPLE_ONE_IN == 0


def gesture_for(short_id: int, user_id: uuid.UUID) -> str:
    return GESTURES[_number(f"attendanz-gesture|{short_id:08x}|{user_id}") % len(GESTURES)]


def selfie_needed(session: ClassSession, user_id: uuid.UUID, device: Device) -> bool:
    # A new phone, or the fingerprints on it changed: the selfie re-verifies it.
    if device.status is DeviceStatus.PENDING_REVERIFICATION:
        return True
    if session.tier is Tier.OPEN:
        return False
    return (
        session.tier is Tier.TEST
        or (session.tier is Tier.TUTORIAL and tutorial_sampled(session.short_id, user_id))
        # No fingerprint-protected key: the selfie is the second factor (ADR 0010).
        or Flag.DEVICE_KEY_NOT_BIOMETRIC in device.trust_flags
    )


def decode_jpeg(b64: str) -> bytes:
    """The bytes of a base64 JPEG. Raises ValueError for anything else or anything big."""
    try:
        raw = base64.b64decode(b64, validate=True)
    except binascii.Error:
        raise ValueError("must be standard base64") from None
    if len(raw) > MAX_PHOTO_BYTES:
        raise ValueError(f"the photo must be at most {MAX_PHOTO_BYTES} bytes")
    if not (raw.startswith(b"\xff\xd8\xff") and raw.endswith(b"\xff\xd9")):
        raise ValueError("the photo must be a JPEG")
    return raw


def selfie_aad(checkin_id: uuid.UUID) -> bytes:
    """Binds a stored selfie to its check-in, so it cannot be moved to another row."""
    return b"selfie:" + checkin_id.bytes


def photo_aad(user_id: uuid.UUID) -> bytes:
    return b"photo:" + user_id.bytes
