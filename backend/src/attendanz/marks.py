"""Marking attendance by hand, for a student who could not check in (ADR 0025).

Only the class rep and assistant reps, never for themselves. Who marked and why stays on the
record and is shown to them and to the student. A mark can be undone.
"""

import enum
import secrets
import uuid
from datetime import datetime

from sqlalchemy.orm import Session

from attendanz.crypto.token import window_at
from attendanz.models import Checkin, CheckinStatus, ClassSession, User
from attendanz.scoring import Flag


class MarkReason(enum.StrEnum):
    IPHONE = "iphone"  # no Android phone to check in with (ADR 0041)
    NO_PHONE = "no_phone"
    PHONE_DEAD = "phone_dead"
    APP_PROBLEM = "app_problem"
    OTHER = "other"  # needs a note
    NO_REASON = "no_reason"  # the rep chose not to give one; who marked is still kept (ADR 0041)
    # A class taken on paper before Attendanz; only a past class may use it (ADR 0037).
    BEFORE_ATTENDANZ = "before_attendanz"


class AlreadyRecorded(Exception):
    """They are already present, or their check-in is waiting for review."""


def mark_present(
    db: Session,
    session: ClassSession,
    existing: Checkin | None,
    student: User,
    by: User,
    reason: MarkReason,
    note: str | None,
    now: datetime,
) -> Checkin:
    if existing is None:
        existing = Checkin(
            id=uuid.uuid4(),
            session_id=session.id,
            user_id=student.id,
            device_id=None,
            window=window_at(now),
            client_timestamp_ms=int(now.timestamp() * 1000),
            received_at=now,
            signals=[],
            proven_signals=[],
            nonce=secrets.token_bytes(16),
            offline=False,
            flags=[],
            score=100,
            status=CheckinStatus.ACCEPTED,
        )
        db.add(existing)
    elif existing.status is CheckinStatus.REJECTED:
        existing.status = CheckinStatus.ACCEPTED
    else:
        raise AlreadyRecorded
    existing.flags = [*existing.flags, Flag.MARKED_BY_HAND]
    existing.marked_by_id = by.id
    existing.mark_reason = reason.value
    existing.mark_note = note
    return existing


def unmark(db: Session, checkin: Checkin) -> None:
    """Put things back as they were: no record, or the refused check-in."""
    if checkin.device_id is None:
        db.delete(checkin)
        return
    checkin.status = CheckinStatus.REJECTED
    checkin.flags = [f for f in checkin.flags if f != Flag.MARKED_BY_HAND]
    checkin.marked_by_id = None
    checkin.mark_reason = None
    checkin.mark_note = None
