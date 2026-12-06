"""Sessions made ahead for planned lectures (ADR 0018).

A rep's phone downloads them while it has the internet, so it can start a lecture later with
none. A prepared session is an ordinary session row with `prepared` set: until someone starts
it, `started_at` is the earliest start the lecture allows and `expires_at` is the lecture's
end, so check-ins whose windows fall inside the lecture are accepted whether or not the
start was ever reported.

Dropping one (the timetable changed, the lecture was cancelled, an assistant was removed)
*retires* it: `ended_at` is set to now and nothing is deleted. Check-ins from a phone that
already started it still find their session, but windows after the retirement are outside
the session and go to review.
"""

import secrets
import uuid
from collections.abc import Iterable
from datetime import datetime, timedelta

from sqlalchemy import select, update
from sqlalchemy.orm import Session

from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.token import SECRET_BYTES
from attendanz.models import ClassRoleRow, ClassSession, Course, Lecture, Tier, User

EARLY_START = timedelta(minutes=15)  # a lecture's session may start this early
PREPARE_AHEAD = timedelta(hours=24)


def short_hex(short_id: int) -> str:
    return f"{short_id:08x}"


def new_short_id(db: Session, now: datetime) -> int:
    """A random 32-bit id not used by any session that is or will be open."""
    taken = set(
        db.scalars(
            select(ClassSession.short_id).where(
                ClassSession.ended_at.is_(None), ClassSession.expires_at > now
            )
        )
    )
    short_id = secrets.randbits(32)
    while short_id in taken:
        short_id = secrets.randbits(32)
    return short_id


def retire(
    db: Session,
    now: datetime,
    *,
    lecture_ids: Iterable[uuid.UUID] | None = None,
    course_ids: Iterable[uuid.UUID] | None = None,
) -> None:
    """Retire unstarted prepared sessions of the given lectures or courses. Caller commits."""
    stmt = (
        update(ClassSession)
        .where(ClassSession.prepared.is_(True), ClassSession.ended_at.is_(None))
        .values(ended_at=now)
    )
    if lecture_ids is not None:
        stmt = stmt.where(ClassSession.lecture_id.in_(list(lecture_ids)))
    if course_ids is not None:
        stmt = stmt.where(ClassSession.course_id.in_(list(course_ids)))
    db.execute(stmt.execution_options(synchronize_session=False))


def prepare_for(
    db: Session, user: User, now: datetime, box: SecretBox
) -> list[tuple[ClassSession, Course, Lecture]]:
    """Make (if missing) and list the prepared sessions of the lectures the user runs that
    start within 24 hours. Caller commits."""
    class_ids = select(ClassRoleRow.class_id).where(ClassRoleRow.user_id == user.id)
    due = db.execute(
        select(Lecture, Course)
        .join(Course, Course.id == Lecture.course_id)
        .where(
            Course.class_id.in_(class_ids),
            Lecture.cancelled_at.is_(None),
            Lecture.ends_at > now,
            Lecture.starts_at <= now + PREPARE_AHEAD,
        )
        .order_by(Lecture.starts_at, Course.code)
    ).all()
    out: list[tuple[ClassSession, Course, Lecture]] = []
    for lecture, course in due:
        # One at a time per course, so two reps' phones cannot each make one.
        db.execute(select(Course.id).where(Course.id == course.id).with_for_update())
        existing = db.scalars(
            select(ClassSession)
            .where(ClassSession.lecture_id == lecture.id)
            .order_by(ClassSession.started_at.desc())
        ).all()
        if any(not s.prepared for s in existing):
            continue  # already started: the live session is what phones use
        current = next((s for s in existing if s.ended_at is None), None)
        if current is None:
            session_id = uuid.uuid4()
            current = ClassSession(
                id=session_id,
                course_id=course.id,
                started_by=user.id,
                tier=Tier.LECTURE,
                lecture_id=lecture.id,
                relay_enabled=False,
                prepared=True,
                short_id=new_short_id(db, now),
                secret_enc=box.seal(secrets.token_bytes(SECRET_BYTES), session_id.bytes),
                started_at=lecture.starts_at - EARLY_START,
                expires_at=lecture.ends_at,
            )
            db.add(current)
            db.flush()
        out.append((current, course, lecture))
    return out
