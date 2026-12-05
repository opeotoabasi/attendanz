"""Attendance sessions. Only a course's lecturer or class rep can start or end one."""

import base64
import logging
import os
import secrets
import uuid
from datetime import datetime, timedelta

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel
from sqlalchemy import select

from attendanz.api.courses import require_runner
from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.token import SECRET_BYTES, WINDOW_SECONDS
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, CurrentUser, Student
from attendanz.models import (
    Checkin,
    CheckinStatus,
    ClassSession,
    Course,
    CourseMember,
    MemberRole,
    Tier,
    User,
)

log = logging.getLogger(__name__)
router = APIRouter(prefix="/sessions", tags=["sessions"])


class StartSessionIn(BaseModel):
    course_id: uuid.UUID
    tier: Tier = Tier.LECTURE
    relay_enabled: bool = False


class BroadcastOut(BaseModel):
    """Everything the broadcasting phone needs. Never sent to students."""

    session_id: uuid.UUID
    short_id: str  # 8 hex chars, carried in the Bluetooth advert
    secret: str  # base64, 32 bytes
    window_seconds: int
    server_time_ms: int  # the app uses this to correct its clock
    started_at: datetime
    expires_at: datetime
    tier: Tier
    relay_enabled: bool
    confirmed: bool


class SessionOut(BaseModel):
    session_id: uuid.UUID
    course_id: uuid.UUID
    course_code: str
    course_title: str
    short_id: str
    tier: Tier
    started_at: datetime
    expires_at: datetime
    ended_at: datetime | None
    confirmed: bool


class AttendanceRow(BaseModel):
    checkin_id: uuid.UUID
    user_id: uuid.UUID
    email: str
    matric_no: str | None
    name: str | None
    status: CheckinStatus
    score: int
    offline: bool
    flags: list[str]
    signals: list[str]
    received_at: datetime


def _short_hex(short_id: int) -> str:
    return f"{short_id:08x}"


def _broadcast(s: ClassSession, box: SecretBox, now: datetime) -> BroadcastOut:
    secret = box.open(s.secret_enc, s.id.bytes)
    return BroadcastOut(
        session_id=s.id,
        short_id=_short_hex(s.short_id),
        secret=base64.b64encode(secret).decode("ascii"),
        window_seconds=WINDOW_SECONDS,
        server_time_ms=int(now.timestamp() * 1000),
        started_at=s.started_at,
        expires_at=s.expires_at,
        tier=s.tier,
        relay_enabled=s.relay_enabled,
        confirmed=s.confirmed,
    )


def _live_short_ids(db: DB, now: datetime) -> set[int]:
    return set(
        db.scalars(
            select(ClassSession.short_id).where(
                ClassSession.ended_at.is_(None), ClassSession.expires_at > now
            )
        )
    )


def _get_session(db: DB, session_id: uuid.UUID) -> ClassSession:
    s = db.get(ClassSession, session_id)
    if s is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "session not found")
    return s


@router.post("", status_code=status.HTTP_201_CREATED)
def start_session(
    body: StartSessionIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    box: AppSecretBox,
    settings: AppSettings,
) -> BroadcastOut:
    member = require_runner(db, body.course_id, user)
    now = clock.now()

    # Serialise starts for this course so two phones cannot both open a session.
    db.execute(select(Course.id).where(Course.id == body.course_id).with_for_update())
    live = db.scalar(
        select(ClassSession.id).where(
            ClassSession.course_id == body.course_id,
            ClassSession.ended_at.is_(None),
            ClassSession.expires_at > now,
        )
    )
    if live is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "this course already has a live session")

    taken = _live_short_ids(db, now)
    short_id = secrets.randbits(32)
    while short_id in taken:
        short_id = secrets.randbits(32)

    # Unconfirmed if a class rep starts it before the lecturer confirmed them (ADR 0003).
    confirmed = member is None or member.role is MemberRole.LECTURER or member.confirmed

    session_id = uuid.uuid4()
    secret = os.urandom(SECRET_BYTES)
    s = ClassSession(
        id=session_id,
        course_id=body.course_id,
        started_by=user.id,
        tier=body.tier,
        relay_enabled=body.relay_enabled,
        confirmed=confirmed,
        short_id=short_id,
        secret_enc=box.seal(secret, session_id.bytes),
        started_at=now,
        expires_at=now + timedelta(hours=settings.session_max_hours),
    )
    db.add(s)
    db.commit()
    log.info(
        "session started session=%s course=%s by=%s tier=%s confirmed=%s",
        s.id,
        s.course_id,
        user.id,
        s.tier.value,
        confirmed,
    )
    return _broadcast(s, box, now)


@router.get("/active")
def active_sessions(user: Student, db: DB, clock: AppClock) -> list[SessionOut]:
    """Live sessions for courses the student is enrolled in (as student or class rep)."""
    now = clock.now()
    rows = db.execute(
        select(ClassSession, Course)
        .join(Course, Course.id == ClassSession.course_id)
        .join(CourseMember, CourseMember.course_id == Course.id)
        .where(
            CourseMember.user_id == user.id,
            CourseMember.role.in_([MemberRole.STUDENT, MemberRole.CLASS_REP]),
            ClassSession.ended_at.is_(None),
            ClassSession.expires_at > now,
        )
        .order_by(ClassSession.started_at)
    ).all()
    return [_session_out(s, c) for s, c in rows]


@router.get("/running")
def running_sessions(user: CurrentUser, db: DB, clock: AppClock) -> list[SessionOut]:
    """Live sessions of courses the caller runs (lecturer or class rep), so a phone that
    did not start a session, or lost track of it, can resume or end it. No secret here:
    GET /sessions/{id}/broadcast gives that."""
    now = clock.now()
    rows = db.execute(
        select(ClassSession, Course)
        .join(Course, Course.id == ClassSession.course_id)
        .join(CourseMember, CourseMember.course_id == Course.id)
        .where(
            CourseMember.user_id == user.id,
            CourseMember.role.in_([MemberRole.LECTURER, MemberRole.CLASS_REP]),
            ClassSession.ended_at.is_(None),
            ClassSession.expires_at > now,
        )
        .order_by(ClassSession.started_at)
    ).all()
    return [_session_out(s, c) for s, c in rows]


def _session_out(s: ClassSession, c: Course) -> SessionOut:
    return SessionOut(
        session_id=s.id,
        course_id=c.id,
        course_code=c.code,
        course_title=c.title,
        short_id=_short_hex(s.short_id),
        tier=s.tier,
        started_at=s.started_at,
        expires_at=s.expires_at,
        ended_at=s.ended_at,
        confirmed=s.confirmed,
    )


@router.get("/{session_id}/broadcast")
def broadcast_details(
    session_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock, box: AppSecretBox
) -> BroadcastOut:
    """Re-fetch the secret, e.g. after the broadcasting app restarts. Runners only."""
    s = _get_session(db, session_id)
    require_runner(db, s.course_id, user)
    now = clock.now()
    if not s.is_live(now):
        raise HTTPException(status.HTTP_409_CONFLICT, "session is not live")
    return _broadcast(s, box, now)


@router.post("/{session_id}/end")
def end_session(session_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock) -> SessionOut:
    s = _get_session(db, session_id)
    require_runner(db, s.course_id, user)
    now = clock.now()
    if s.ended_at is None:
        s.ended_at = min(now, s.expires_at)
        db.commit()
        log.info("session ended session=%s by=%s", s.id, user.id)
    course = db.get(Course, s.course_id)
    assert course is not None  # noqa: S101 (foreign key guarantees it)
    return _session_out(s, course)


@router.get("/{session_id}/checkins")
def session_checkins(session_id: uuid.UUID, user: CurrentUser, db: DB) -> list[AttendanceRow]:
    s = _get_session(db, session_id)
    require_runner(db, s.course_id, user)
    rows = db.execute(
        select(Checkin, User)
        .join(User, User.id == Checkin.user_id)
        .where(Checkin.session_id == s.id)
        .order_by(Checkin.received_at)
    ).all()
    return [
        AttendanceRow(
            checkin_id=c.id,
            user_id=u.id,
            email=u.email,
            matric_no=u.matric_no,
            name=u.name,
            status=c.status,
            score=c.score,
            offline=c.offline,
            flags=c.flags,
            signals=c.signals,
            received_at=c.received_at,
        )
        for c, u in rows
    ]
