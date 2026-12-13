"""Whoever starts a class is marked present at it (ADR 0023)."""

import secrets
import uuid
from datetime import datetime

from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session

from attendanz.classes import takes_course
from attendanz.crypto.token import window_at
from attendanz.models import Checkin, CheckinStatus, ClassSession, Course, User
from attendanz.scoring import Flag


def mark_starter_present(
    db: Session, session: ClassSession, course: Course, user: User, at: datetime
) -> None:
    """An accepted check-in with no phone, no room signal and its own flag, so a register never
    passes it off as a proven one. Nothing if they do not take the course, or already have a
    check-in here. Caller commits."""
    if not takes_course(db, course, user):
        return
    db.flush()  # the session itself may be new
    db.execute(
        insert(Checkin)
        .values(
            id=uuid.uuid4(),
            session_id=session.id,
            user_id=user.id,
            device_id=None,
            window=window_at(at),
            client_timestamp_ms=int(at.timestamp() * 1000),
            received_at=at,
            signals=[],
            proven_signals=[],
            nonce=secrets.token_bytes(16),
            offline=False,
            flags=[Flag.STARTED_THE_SESSION],
            score=100,
            status=CheckinStatus.ACCEPTED,
        )
        .on_conflict_do_nothing(index_elements=[Checkin.session_id, Checkin.user_id])
    )
