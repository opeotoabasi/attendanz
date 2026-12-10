"""Who attended, for the class rep and assistants: on screen and as CSV."""

import re
import uuid
from datetime import date, datetime

from fastapi import APIRouter, HTTPException, Response, status
from pydantic import BaseModel

from attendanz import pdf, register
from attendanz.classes import get_class, get_course, require_course_runner
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser
from attendanz.models import ClassSession, Course, Tier

router = APIRouter(tags=["register"])


class HeldSessionOut(BaseModel):
    session_id: uuid.UUID
    started_at: datetime
    tier: Tier
    present: int
    to_review: int
    not_accepted: int


class RegisterRowOut(BaseModel):
    user_id: uuid.UUID
    matric_no: str | None
    name: str | None
    email: str
    state: register.State
    received_at: datetime | None
    flags: list[str]


def _session(db: DB, session_id: uuid.UUID, user: CurrentUser) -> tuple[Course, ClassSession]:
    s = db.get(ClassSession, session_id)
    if s is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "session not found")
    require_course_runner(db, s.course_id, user)
    return get_course(db, s.course_id), s


def _download(text: str, name: str) -> Response:
    safe = re.sub(r"[^A-Za-z0-9_-]+", "-", name).strip("-") or "attendance"
    return Response(
        text.encode("utf-8"),
        media_type="text/csv; charset=utf-8",
        headers={
            "Content-Disposition": f'attachment; filename="{safe}.csv"',
            "Cache-Control": "no-store",
        },
    )


@router.get("/courses/{course_id}/sessions")
def course_sessions(course_id: uuid.UUID, user: CurrentUser, db: DB) -> list[HeldSessionOut]:
    """Sessions held for the course, newest first."""
    course = require_course_runner(db, course_id, user)
    sessions = register.held_sessions(db, course)
    _, checkins = register.register(db, course, sessions)
    out = []
    for s in reversed(sessions):
        states = [register.state_of(c) for (sid, _), c in checkins.items() if sid == s.id]
        out.append(
            HeldSessionOut(
                session_id=s.id,
                started_at=s.started_at,
                tier=s.tier,
                present=states.count("present"),
                to_review=states.count("to_review"),
                not_accepted=states.count("not_accepted"),
            )
        )
    return out


@router.get("/sessions/{session_id}/register")
def session_register(session_id: uuid.UUID, user: CurrentUser, db: DB) -> list[RegisterRowOut]:
    course, s = _session(db, session_id, user)
    return [
        RegisterRowOut(
            user_id=e.user.id,
            matric_no=e.user.matric_no,
            name=e.user.name,
            email=e.user.email,
            state=e.state,
            received_at=None if e.checkin is None else e.checkin.received_at,
            flags=[] if e.checkin is None else e.checkin.flags,
        )
        for e in register.session_entries(db, course, s)
    ]


@router.get("/sessions/{session_id}/register.csv")
def session_register_csv(session_id: uuid.UUID, user: CurrentUser, db: DB) -> Response:
    course, s = _session(db, session_id, user)
    return _download(
        register.session_csv(db, course, s), f"{course.code}-{register.session_label(s)}"
    )


def _pdf(data: bytes, name: str) -> Response:
    safe = re.sub(r"[^A-Za-z0-9_-]+", "-", name).strip("-") or "attendance"
    return Response(
        data,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{safe}.pdf"',
            "Cache-Control": "no-store",
        },
    )


@router.get("/sessions/{session_id}/register.pdf")
def session_register_pdf(
    session_id: uuid.UUID,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
    absent: bool = False,
) -> Response:
    """The printed sheet for one class meeting."""
    course, s = _session(db, session_id, user)
    data = pdf.session_pdf(
        db,
        course,
        get_class(db, course.class_id),
        s,
        school=settings.school_name,
        printed_by=user,
        now=clock.now(),
        absent=absent,
    )
    return _pdf(data, f"{course.code}-{register.session_label(s)}")


@router.get("/courses/{course_id}/register.pdf")
def course_register_pdf(
    course_id: uuid.UUID,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
    start: date | None = None,
    end: date | None = None,
    detail: bool = False,
    absent: bool = False,
) -> Response:
    """Each student's attendance over the course (or the Nigerian dates `start` to `end`),
    with every class sheet after it when `detail` is set."""
    course = require_course_runner(db, course_id, user)
    if start is not None and end is not None and end < start:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "end is before start")
    data = pdf.course_pdf(
        db,
        course,
        get_class(db, course.class_id),
        school=settings.school_name,
        printed_by=user,
        now=clock.now(),
        start=start,
        end=end,
        detail=detail,
        absent=absent,
    )
    return _pdf(data, f"{course.code}-attendance")


@router.get("/courses/{course_id}/register.csv")
def course_register_csv(course_id: uuid.UUID, user: CurrentUser, db: DB) -> Response:
    course = require_course_runner(db, course_id, user)
    return _download(register.course_csv(db, course), f"{course.code}-attendance")
