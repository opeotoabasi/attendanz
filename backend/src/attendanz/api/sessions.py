"""Attendance sessions. Only the class rep or an assistant rep can start or end one (ADR 0013)."""

import base64
import logging
import os
import uuid
from datetime import UTC, datetime, timedelta

from fastapi import APIRouter, BackgroundTasks, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz.api.notifications import notify_session_open
from attendanz.classes import enrolled_courses, get_class, require_course_runner
from attendanz.config import Settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.token import SECRET_BYTES, WINDOW_SECONDS
from attendanz.demo import DEPT as DEMO_DEPT
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, CurrentUser, Student
from attendanz.host import mark_starter_present
from attendanz.models import (
    Checkin,
    CheckinStatus,
    ClassRoleRow,
    ClassSession,
    Course,
    Lecture,
    Tier,
    User,
)
from attendanz.prepared import EARLY_START, new_short_id, prepare_for, short_hex

log = logging.getLogger(__name__)
router = APIRouter(prefix="/sessions", tags=["sessions"])


class StartSessionIn(BaseModel):
    course_id: uuid.UUID
    # The planned lecture (ADR 0014). Leave out for an unscheduled session.
    lecture_id: uuid.UUID | None = None
    tier: Tier = Tier.LECTURE
    relay_enabled: bool = False
    # How long students can check in. Left out: until it is ended, or the longest allowed.
    minutes: int | None = Field(default=None, ge=1, le=240)


class ExtendIn(BaseModel):
    minutes: int = Field(ge=1, le=60)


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
    lecture_id: uuid.UUID | None


class SessionOut(BaseModel):
    session_id: uuid.UUID
    course_id: uuid.UUID
    course_code: str
    course_title: str
    short_id: str
    tier: Tier
    lecture_id: uuid.UUID | None
    started_at: datetime
    expires_at: datetime
    ended_at: datetime | None


class ActiveSessionOut(SessionOut):
    """With my own check-in, if I have one, so a phone that did not make it knows."""

    my_status: CheckinStatus | None = None
    my_checkin_at: datetime | None = None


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


class PreparedOut(BroadcastOut):
    """A session made ahead for a planned lecture (ADR 0018). Reps' phones keep it so they
    can start the lecture with no internet."""

    course_id: uuid.UUID
    course_code: str
    course_title: str
    lecture_starts_at: datetime
    lecture_ends_at: datetime
    venue: str | None
    # How long a session lasts once started, so a phone can start one with no internet and
    # stop at the same time as an online start would.
    max_session_seconds: int


class ReportIn(BaseModel):
    """What a phone that started a prepared session offline tells the server later."""

    started_at: datetime
    ended_at: datetime | None = None


def _broadcast(s: ClassSession, box: SecretBox, now: datetime) -> BroadcastOut:
    secret = box.open(s.secret_enc, s.id.bytes)
    return BroadcastOut(
        session_id=s.id,
        short_id=short_hex(s.short_id),
        secret=base64.b64encode(secret).decode("ascii"),
        window_seconds=WINDOW_SECONDS,
        server_time_ms=int(now.timestamp() * 1000),
        started_at=s.started_at,
        expires_at=s.expires_at,
        tier=s.tier,
        relay_enabled=s.relay_enabled,
        lecture_id=s.lecture_id,
    )


def _get_session(db: DB, session_id: uuid.UUID) -> ClassSession:
    s = db.get(ClassSession, session_id)
    if s is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "session not found")
    return s


def _check_lecture(db: DB, lecture_id: uuid.UUID, course_id: uuid.UUID, now: datetime) -> None:
    lecture = db.get(Lecture, lecture_id)
    if lecture is None or lecture.course_id != course_id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "lecture not found for this course")
    if lecture.cancelled_at is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "that lecture was cancelled")
    if now < lecture.starts_at - EARLY_START:
        minutes = int(EARLY_START.total_seconds() // 60)
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            f"too early: you can start {minutes} minutes before the lecture",
        )
    if now > lecture.ends_at:
        raise HTTPException(
            status.HTTP_409_CONFLICT, "that lecture is over; start an unscheduled session instead"
        )


@router.post("", status_code=status.HTTP_201_CREATED)
def start_session(
    body: StartSessionIn,
    request: Request,
    background: BackgroundTasks,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    box: AppSecretBox,
    settings: AppSettings,
) -> BroadcastOut:
    of_course = require_course_runner(db, body.course_id, user)
    if get_class(db, of_course.class_id).dept == DEMO_DEPT and body.tier in (
        Tier.TEST,
        Tier.TUTORIAL,
    ):
        raise HTTPException(
            status.HTTP_409_CONFLICT, "The demo takes no selfies: pick Open or Lecture."
        )
    now = clock.now()
    if body.lecture_id is not None:
        _check_lecture(db, body.lecture_id, body.course_id, now)

    # Serialise starts for this course so two phones cannot both open a session.
    db.execute(select(Course.id).where(Course.id == body.course_id).with_for_update())
    live = db.scalar(
        select(ClassSession.id).where(
            ClassSession.course_id == body.course_id,
            ClassSession.prepared.is_(False),
            ClassSession.ended_at.is_(None),
            ClassSession.expires_at > now,
        )
    )
    expires_at = now + _longest(settings, body.minutes)
    if live is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "this course already has a live session")

    # A planned lecture may already have a session made ahead: every phone of the class then
    # broadcasts that same one (ADR 0018). Its started_at stays the earliest start the lecture
    # allows, so tokens from a phone that started it offline earlier are still inside it.
    s = None
    if body.lecture_id is not None:
        s = db.scalar(
            select(ClassSession)
            .where(
                ClassSession.lecture_id == body.lecture_id,
                ClassSession.prepared.is_(True),
                ClassSession.ended_at.is_(None),
            )
            .with_for_update()
        )
    if s is not None:
        s.prepared = False
        s.started_by = user.id
        s.tier = body.tier
        s.relay_enabled = body.relay_enabled
        s.expires_at = expires_at
    else:
        session_id = uuid.uuid4()
        secret = os.urandom(SECRET_BYTES)
        s = ClassSession(
            id=session_id,
            course_id=body.course_id,
            started_by=user.id,
            tier=body.tier,
            lecture_id=body.lecture_id,
            relay_enabled=body.relay_enabled,
            short_id=new_short_id(db, now),
            secret_enc=box.seal(secret, session_id.bytes),
            started_at=now,
            expires_at=expires_at,
        )
        db.add(s)
    course = db.get(Course, body.course_id)
    assert course is not None  # noqa: S101 (locked above)
    mark_starter_present(db, s, course, user, now)
    db.commit()
    log.info(
        "session started session=%s course=%s by=%s tier=%s lecture=%s",
        s.id,
        s.course_id,
        user.id,
        s.tier.value,
        s.lecture_id or "unscheduled",
    )
    _tell_the_class(request, background, s, now)
    return _broadcast(s, box, now)


def _longest(settings: Settings, minutes: int | None) -> timedelta:
    most = timedelta(hours=settings.session_max_hours)
    return most if minutes is None else min(timedelta(minutes=minutes), most)


def _tell_the_class(
    request: Request, background: BackgroundTasks, s: ClassSession, now: datetime
) -> None:
    state = request.app.state
    background.add_task(
        notify_session_open,
        state.session_factory,
        state.notifier,
        s.id,
        int(now.timestamp() * 1000),
    )


@router.post("/{session_id}/extend")
def extend_session(
    session_id: uuid.UUID,
    body: ExtendIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
) -> SessionOut:
    """Keep a live session open longer, up to the longest allowed from now."""
    s = _get_session(db, session_id)
    course = require_course_runner(db, s.course_id, user)
    db.refresh(s, with_for_update=True)
    now = clock.now()
    if not s.is_live(now):
        raise HTTPException(status.HTTP_409_CONFLICT, "that session is over; start a new one")
    s.expires_at = min(
        s.expires_at + timedelta(minutes=body.minutes), now + _longest(settings, None)
    )
    db.commit()
    log.info("session extended session=%s by=%s minutes=%d", s.id, user.id, body.minutes)
    return _session_out(s, course)


@router.get("/active")
def active_sessions(user: Student, db: DB, clock: AppClock) -> list[ActiveSessionOut]:
    """Live sessions for courses the student takes, and whether they have checked in."""
    now = clock.now()
    rows = db.execute(
        select(ClassSession, Course, Checkin)
        .join(Course, Course.id == ClassSession.course_id)
        .outerjoin(Checkin, (Checkin.session_id == ClassSession.id) & (Checkin.user_id == user.id))
        .where(
            Course.id.in_(enrolled_courses(user)),
            ClassSession.ended_at.is_(None),
            ClassSession.started_at <= now,
            ClassSession.expires_at > now,
        )
        .order_by(ClassSession.started_at)
    ).all()
    return [
        ActiveSessionOut(
            **_session_out(s, course).model_dump(),
            my_status=None if mine is None else mine.status,
            my_checkin_at=None if mine is None else mine.received_at,
        )
        for s, course, mine in rows
    ]


@router.get("/running")
def running_sessions(user: CurrentUser, db: DB, clock: AppClock) -> list[SessionOut]:
    """Live sessions of courses the caller runs (class rep or assistant), so a phone that
    did not start a session, or lost track of it, can resume or end it. No secret here:
    GET /sessions/{id}/broadcast gives that."""
    now = clock.now()
    rows = db.execute(
        select(ClassSession, Course)
        .join(Course, Course.id == ClassSession.course_id)
        .join(ClassRoleRow, ClassRoleRow.class_id == Course.class_id)
        .where(
            ClassRoleRow.user_id == user.id,
            ClassSession.prepared.is_(False),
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
        short_id=short_hex(s.short_id),
        tier=s.tier,
        lecture_id=s.lecture_id,
        started_at=s.started_at,
        expires_at=s.expires_at,
        ended_at=s.ended_at,
    )


@router.get("/prepared")
def prepared_sessions(
    user: CurrentUser, db: DB, clock: AppClock, box: AppSecretBox, settings: AppSettings
) -> list[PreparedOut]:
    """Sessions made ahead for the planned lectures of my classes in the next 24 hours, with
    their secrets, so this phone can start one with no internet (ADR 0018). Reps and
    assistants only; nobody else has a class to run."""
    now = clock.now()
    made = prepare_for(db, user, now, box)
    db.commit()
    out = []
    for s, course, lecture in made:
        b = _broadcast(s, box, now)
        out.append(
            PreparedOut(
                **b.model_dump(),
                course_id=course.id,
                course_code=course.code,
                course_title=course.title,
                lecture_starts_at=lecture.starts_at.astimezone(UTC),
                lecture_ends_at=lecture.ends_at.astimezone(UTC),
                venue=lecture.venue,
                max_session_seconds=settings.session_max_hours * 3600,
            )
        )
    return out


@router.post("/{session_id}/report")
def report_offline_start(
    session_id: uuid.UUID,
    body: ReportIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
) -> SessionOut:
    """A phone that started a prepared session with no internet says so now (ADR 0018).

    The session counts as started. `started_at` stays the earliest start the lecture allows,
    so no token already issued falls outside it; the reported start only sets how long the
    session lasts, as for an online start."""
    s = _get_session(db, session_id)
    course = require_course_runner(db, s.course_id, user)
    now = clock.now()
    if s.prepared:
        if s.ended_at is not None:
            raise HTTPException(
                status.HTTP_409_CONFLICT,
                "that session was replaced after the timetable changed",
            )
        started = min(max(body.started_at, s.started_at), now)
        s.prepared = False
        s.started_by = user.id
        s.expires_at = max(s.expires_at, started + timedelta(hours=settings.session_max_hours))
        mark_starter_present(db, s, course, user, started)
    if body.ended_at is not None and s.ended_at is None:
        s.ended_at = min(max(body.ended_at, s.started_at), s.expires_at, now)
    db.commit()
    log.info("offline session reported session=%s by=%s", s.id, user.id)
    return _session_out(s, course)


@router.get("/{session_id}/broadcast")
def broadcast_details(
    session_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock, box: AppSecretBox
) -> BroadcastOut:
    """Re-fetch the secret, e.g. after the broadcasting app restarts. Runners only."""
    s = _get_session(db, session_id)
    require_course_runner(db, s.course_id, user)
    now = clock.now()
    if not s.is_live(now):
        raise HTTPException(status.HTTP_409_CONFLICT, "session is not live")
    return _broadcast(s, box, now)


@router.post("/{session_id}/end")
def end_session(session_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock) -> SessionOut:
    s = _get_session(db, session_id)
    course = require_course_runner(db, s.course_id, user)
    now = clock.now()
    if s.ended_at is None:
        if s.prepared:
            # Started with no internet, and its end reached us before the report of its start.
            s.prepared = False
            s.started_by = user.id
            mark_starter_present(db, s, course, user, now)
        s.ended_at = min(max(now, s.started_at), s.expires_at)
        db.commit()
        log.info("session ended session=%s by=%s", s.id, user.id)
    return _session_out(s, course)


@router.get("/{session_id}/checkins")
def session_checkins(session_id: uuid.UUID, user: CurrentUser, db: DB) -> list[AttendanceRow]:
    s = _get_session(db, session_id)
    require_course_runner(db, s.course_id, user)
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
