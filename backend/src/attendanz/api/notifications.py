"""Which phones to tell when a class opens (ADR 0022). Off until the student turns it on."""

import logging
import uuid

from fastapi import APIRouter, status
from pydantic import BaseModel, Field
from sqlalchemy import delete, select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session, sessionmaker

from attendanz.classes import course_students
from attendanz.deps import DB, AppClock, Student
from attendanz.models import ClassSession, Course, PushToken
from attendanz.notifier import Notifier, SessionNotice

log = logging.getLogger(__name__)
router = APIRouter(prefix="/me/push-token", tags=["notifications"])


class PushTokenIn(BaseModel):
    token: str = Field(min_length=20, max_length=4096)


@router.put("", status_code=status.HTTP_204_NO_CONTENT)
def save_push_token(body: PushTokenIn, user: Student, db: DB, clock: AppClock) -> None:
    """Notify this phone. One phone a student, and a phone belongs to whoever signed in last."""
    now = clock.now()
    db.execute(delete(PushToken).where(PushToken.user_id == user.id, PushToken.token != body.token))
    db.execute(
        insert(PushToken)
        .values(token=body.token, user_id=user.id, updated_at=now)
        .on_conflict_do_update(
            index_elements=[PushToken.token], set_={"user_id": user.id, "updated_at": now}
        )
    )
    db.commit()


@router.delete("", status_code=status.HTTP_204_NO_CONTENT)
def forget_push_token(user: Student, db: DB) -> None:
    db.execute(delete(PushToken).where(PushToken.user_id == user.id))
    db.commit()


def notify_session_open(
    factory: sessionmaker[Session], notifier: Notifier, session_id: uuid.UUID, now_ms: int
) -> None:
    """Runs after the reply to the rep, so starting a session never waits for Google. Everyone
    who takes the course and asked to be told, except the person who started it."""
    with factory() as db:
        s = db.get(ClassSession, session_id)
        course = db.get(Course, s.course_id) if s is not None else None
        if s is None or course is None:
            return
        closes_ms = int(s.closes_at().timestamp() * 1000)
        ids = {u.id for u, _ in course_students(db, course)} - {s.started_by}
        tokens = list(db.scalars(select(PushToken.token).where(PushToken.user_id.in_(ids))))
        if not tokens or closes_ms <= now_ms:
            return
        notice = SessionNotice(
            session_id=str(s.id),
            course_code=course.code,
            course_title=course.title,
            closes_at_ms=closes_ms,
            ttl_seconds=max(1, (closes_ms - now_ms) // 1000),
        )
        gone = notifier.send(tokens, notice)
        if gone:
            db.execute(delete(PushToken).where(PushToken.token.in_(gone)))
            db.commit()
        log.info("session notice session=%s phones=%d gone=%d", s.id, len(tokens), len(gone))
