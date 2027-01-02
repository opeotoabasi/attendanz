"""Who attended, for the class rep and assistants: on screen and as CSV."""

import logging
import os
import re
import uuid
from datetime import date, datetime, timedelta

from fastapi import APIRouter, HTTPException, Response, status
from pydantic import AwareDatetime, BaseModel, Field, model_validator
from sqlalchemy import func, select

from attendanz import demo, marks, pdf, register
from attendanz.classes import (
    enrolled_courses,
    get_class,
    get_course,
    require_course_runner,
    takes_course,
)
from attendanz.crypto.token import SECRET_BYTES
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, CurrentUser, Student
from attendanz.models import Checkin, ClassSession, Course, SchoolClass, Tier, User
from attendanz.prepared import new_short_id
from attendanz.timetable import WAT

log = logging.getLogger(__name__)
router = APIRouter(tags=["register"])


class HeldSessionOut(BaseModel):
    session_id: uuid.UUID
    started_at: datetime
    tier: Tier
    present: int
    to_review: int
    not_accepted: int
    # Taken on paper before Attendanz and entered afterwards (ADR 0037).
    on_paper: bool = False


class RegisterRowOut(BaseModel):
    user_id: uuid.UUID
    matric_no: str | None
    name: str | None
    email: str
    state: register.State
    received_at: datetime | None
    flags: list[str]
    # Set when a rep or assistant marked them present (ADR 0025).
    marked_by: str | None
    mark_reason: marks.MarkReason | None
    mark_note: str | None


class MarkIn(BaseModel):
    user_id: uuid.UUID
    reason: marks.MarkReason
    note: str | None = Field(default=None, max_length=100)

    @model_validator(mode="after")
    def _note_for_other(self) -> "MarkIn":
        if self.reason is marks.MarkReason.BEFORE_ATTENDANZ:
            raise ValueError("that reason is only for a past class")
        self.note = (self.note or "").strip() or None
        if self.reason is marks.MarkReason.OTHER and self.note is None:
            raise ValueError("say what the other reason is")
        return self


def _who(db: DB, user_id: uuid.UUID | None) -> str | None:
    by = None if user_id is None else db.get(User, user_id)
    return None if by is None else (by.name or by.email)


def _row(db: DB, e: register.Entry) -> RegisterRowOut:
    c = e.checkin
    return RegisterRowOut(
        user_id=e.user.id,
        matric_no=e.user.matric_no,
        name=e.user.name,
        email=e.user.email,
        state=e.state,
        received_at=None if c is None else c.received_at,
        flags=[] if c is None else c.flags,
        marked_by=None if c is None else _who(db, c.marked_by_id),
        mark_reason=None if c is None or c.mark_reason is None else marks.MarkReason(c.mark_reason),
        mark_note=None if c is None else c.mark_note,
    )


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
                on_paper=s.on_paper,
            )
        )
    return out


@router.get("/sessions/{session_id}/register")
def session_register(
    session_id: uuid.UUID, user: CurrentUser, db: DB, order: register.Order = "matric"
) -> list[RegisterRowOut]:
    course, s = _session(db, session_id, user)
    return [_row(db, e) for e in register.session_entries(db, course, s, order)]


def _record(db: DB, session_id: uuid.UUID, user_id: uuid.UUID) -> Checkin | None:
    return db.scalar(
        select(Checkin)
        .where(Checkin.session_id == session_id, Checkin.user_id == user_id)
        .with_for_update()
    )


@router.post("/sessions/{session_id}/marks")
def mark_student(
    session_id: uuid.UUID, body: MarkIn, user: CurrentUser, db: DB, clock: AppClock
) -> RegisterRowOut:
    """Mark a student present who could not check in: absent, or refused at review."""
    course, s = _session(db, session_id, user)
    if body.user_id == user.id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "you cannot mark yourself")
    if s.prepared:
        raise HTTPException(status.HTTP_409_CONFLICT, "this class has not started")
    student = db.get(User, body.user_id)
    if student is None or not takes_course(db, course, student):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such student on this course")
    try:
        checkin = marks.mark_present(
            db,
            s,
            _record(db, s.id, student.id),
            student,
            user,
            body.reason,
            body.note,
            clock.now(),
        )
    except marks.AlreadyRecorded:
        raise HTTPException(
            status.HTTP_409_CONFLICT, "they are already present, or waiting for review"
        ) from None
    db.commit()
    log.info("marked by hand session=%s student=%s by=%s", s.id, student.id, user.id)
    return _row(db, register.Entry(student, checkin))


@router.delete("/sessions/{session_id}/marks/{user_id}", status_code=status.HTTP_204_NO_CONTENT)
def unmark_student(session_id: uuid.UUID, user_id: uuid.UUID, user: CurrentUser, db: DB) -> None:
    _, s = _session(db, session_id, user)
    checkin = _record(db, s.id, user_id)
    if checkin is None or checkin.mark_reason is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "they were not marked by hand")
    marks.unmark(db, checkin)
    db.commit()
    log.info("mark undone session=%s student=%s by=%s", s.id, user_id, user.id)


class ArrivalOut(BaseModel):
    checkin_id: uuid.UUID
    name: str | None
    matric_no: str | None
    received_at: datetime
    state: register.State


class ArrivalsOut(BaseModel):
    students: int
    checked_in: int
    to_review: int
    arrivals: list[ArrivalOut]  # newest first


@router.get("/sessions/{session_id}/arrivals")
def session_arrivals(
    session_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock, after: datetime | None = None
) -> ArrivalsOut:
    """Who has just checked in, for the rep's live screen: small enough to ask for every few
    seconds. `after` leaves out earlier ones (at most 50 are listed). Ask for a little overlap
    and skip the ids already seen: a check-in is dated when it arrives, not when it is saved."""
    if after is not None and after.tzinfo is None:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "after needs a time zone")
    course, s = _session(db, session_id, user)
    demo.classmates_arrive(db, s, course, clock.now())
    db.commit()
    states = [
        register.state_of(c)
        for c in db.scalars(select(Checkin).where(Checkin.session_id == session_id))
    ]
    students, _ = register.register(db, course, [s])
    newest = select(Checkin, User).join(User, User.id == Checkin.user_id)
    newest = newest.where(Checkin.session_id == session_id)
    if after is not None:
        newest = newest.where(Checkin.received_at > after)
    rows = db.execute(newest.order_by(Checkin.received_at.desc()).limit(50)).all()
    return ArrivalsOut(
        students=len(students),
        checked_in=len(states),
        to_review=states.count("to_review"),
        arrivals=[
            ArrivalOut(
                checkin_id=c.id,
                name=u.name,
                matric_no=u.matric_no,
                received_at=c.received_at,
                state=register.state_of(c),
            )
            for c, u in rows
        ],
    )


class MyMarkOut(BaseModel):
    """A class I was marked present at by hand."""

    started_at: datetime
    marked_by: str | None
    reason: marks.MarkReason


class MyCourseOut(BaseModel):
    course_id: uuid.UUID
    code: str
    title: str
    held: int
    present: int
    to_review: int
    marked: list[MyMarkOut]


@router.get("/me/attendance")
def my_attendance(user: Student, db: DB, clock: AppClock) -> list[MyCourseOut]:
    """My own attendance in each course I take: classes held this semester (all of them if the
    class has no semester dates) and how many I was accepted at. A session still open counts
    only once I have checked in to it."""
    now = clock.now()
    out = []
    courses = db.scalars(
        select(Course).where(Course.id.in_(enrolled_courses(user))).order_by(Course.code)
    ).all()
    for course in courses:
        klass = get_class(db, course.class_id)
        sessions = {
            s.id: s
            for s in register.held_sessions(db, course)
            if _in_semester(s.started_at.astimezone(WAT).date(), klass)
        }
        records = db.scalars(
            select(Checkin).where(
                Checkin.user_id == user.id, Checkin.session_id.in_(list(sessions))
            )
        ).all()
        mine = {c.session_id: register.state_of(c) for c in records}
        by_hand = [
            MyMarkOut(
                started_at=sessions[c.session_id].started_at,
                marked_by=_who(db, c.marked_by_id),
                reason=marks.MarkReason(c.mark_reason),
            )
            for c in records
            if c.mark_reason is not None
        ]
        held = [s for s in sessions.values() if s.id in mine or s.closes_at() <= now]
        out.append(
            MyCourseOut(
                course_id=course.id,
                code=course.code,
                title=course.title,
                held=len(held),
                present=list(mine.values()).count("present"),
                to_review=list(mine.values()).count("to_review"),
                marked=sorted(by_hand, key=lambda x: x.started_at, reverse=True),
            )
        )
    return out


def _in_semester(day: date, klass: SchoolClass) -> bool:
    if klass.semester_start is None or klass.semester_end is None:
        return True
    return klass.semester_start <= day <= klass.semester_end


@router.get("/sessions/{session_id}/register.csv")
def session_register_csv(
    session_id: uuid.UUID, user: CurrentUser, db: DB, order: register.Order = "matric"
) -> Response:
    course, s = _session(db, session_id, user)
    return _download(
        register.session_csv(db, course, s, order), f"{course.code}-{register.session_label(s)}"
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
    order: register.Order = "matric",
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
        order=order,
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
    order: register.Order = "matric",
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
        order=order,
    )
    return _pdf(data, f"{course.code}-attendance")


@router.get("/courses/{course_id}/sheet.pdf")
def course_sheet_pdf(
    course_id: uuid.UUID,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
    start: date | None = None,
    end: date | None = None,
    order: register.Order = "matric",
) -> Response:
    """The one-sheet register: every student, a tick for each class attended."""
    course = require_course_runner(db, course_id, user)
    if start is not None and end is not None and end < start:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "end is before start")
    data = pdf.course_sheet_pdf(
        db,
        course,
        get_class(db, course.class_id),
        school=settings.school_name,
        printed_by=user,
        now=clock.now(),
        start=start,
        end=end,
        order=order,
    )
    return _pdf(data, f"{course.code}-sheet")


@router.get("/courses/{course_id}/register.csv")
def course_register_csv(
    course_id: uuid.UUID, user: CurrentUser, db: DB, order: register.Order = "matric"
) -> Response:
    course = require_course_runner(db, course_id, user)
    return _download(register.course_csv(db, course, order), f"{course.code}-attendance")


# --- a class taken before Attendanz was used (ADR 0037) ---

PAST_CLASS_LOOKBACK = timedelta(days=180)  # when the class has no semester dates


class PastClassIn(BaseModel):
    starts_at: AwareDatetime
    minutes: int = Field(default=60, ge=15, le=240)
    user_ids: list[uuid.UUID] = Field(min_length=1, max_length=500)


@router.post("/courses/{course_id}/past-classes", status_code=status.HTTP_201_CREATED)
def add_past_class(
    course_id: uuid.UUID,
    body: PastClassIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    box: AppSecretBox,
) -> HeldSessionOut:
    """Enter a class that was taken on paper: the students listed become present, each marked
    "before Attendanz". The class is born over, so nobody can check in to it. Nobody marks
    themselves (another rep or assistant can mark them afterwards)."""
    course = require_course_runner(db, course_id, user)
    klass = get_class(db, course.class_id)
    now = clock.now()
    ends_at = body.starts_at + timedelta(minutes=body.minutes)
    if ends_at > now:
        raise HTTPException(
            status.HTTP_422_UNPROCESSABLE_CONTENT, "that class has not finished yet"
        )
    day = body.starts_at.astimezone(WAT).date()
    if klass.semester_start is not None and klass.semester_end is not None:
        if not _in_semester(day, klass):
            raise HTTPException(
                status.HTTP_422_UNPROCESSABLE_CONTENT, "that date is outside this semester"
            )
    elif body.starts_at < now - PAST_CLASS_LOOKBACK:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "that date is too long ago")
    ids = list(dict.fromkeys(body.user_ids))
    if user.id in ids:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "you cannot mark yourself")
    students: list[User] = []
    for uid in ids:
        student = db.get(User, uid)
        if student is None or not takes_course(db, course, student):
            raise HTTPException(status.HTTP_404_NOT_FOUND, "someone listed is not on this course")
        students.append(student)
    overlap = db.scalar(
        select(ClassSession.id)
        .where(
            ClassSession.course_id == course.id,
            ClassSession.prepared.is_(False),
            ClassSession.started_at < ends_at,
            func.coalesce(ClassSession.ended_at, ClassSession.expires_at) > body.starts_at,
        )
        .limit(1)
    )
    if overlap is not None:
        raise HTTPException(
            status.HTTP_409_CONFLICT, "another class of this course was held at that time"
        )
    session_id = uuid.uuid4()
    s = ClassSession(
        id=session_id,
        course_id=course.id,
        started_by=user.id,
        tier=Tier.OPEN,
        relay_enabled=False,
        on_paper=True,
        short_id=new_short_id(db, now),
        secret_enc=box.seal(os.urandom(SECRET_BYTES), session_id.bytes),
        started_at=body.starts_at,
        expires_at=ends_at,
        ended_at=ends_at,
    )
    db.add(s)
    db.flush()  # the session row must exist before the marks that point at it
    for student in students:
        marks.mark_present(
            db, s, None, student, user, marks.MarkReason.BEFORE_ATTENDANZ, None, body.starts_at
        )
    db.commit()
    log.info(
        "past class added session=%s course=%s by=%s students=%d",
        s.id,
        course.id,
        user.id,
        len(students),
    )
    return HeldSessionOut(
        session_id=s.id,
        started_at=s.started_at,
        tier=s.tier,
        present=len(students),
        to_review=0,
        not_accepted=0,
        on_paper=True,
    )


@router.delete(
    "/courses/{course_id}/past-classes/{session_id}", status_code=status.HTTP_204_NO_CONTENT
)
def remove_past_class(
    course_id: uuid.UUID, session_id: uuid.UUID, user: CurrentUser, db: DB
) -> None:
    """Undo a past class entered by mistake. Only a class entered this way can be removed."""
    course = require_course_runner(db, course_id, user)
    s = db.get(ClassSession, session_id)
    if s is None or s.course_id != course.id or not s.on_paper:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such past class")
    db.delete(s)  # its marks go with it (cascade)
    db.commit()
    log.info("past class removed session=%s course=%s by=%s", session_id, course.id, user.id)
