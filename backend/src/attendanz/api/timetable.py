"""Timetable: weekly slots, planned lectures, cancellations and extra lectures (ADR 0014).

Times are Nigerian time (WAT). Weekdays are ISO: 1 Monday ... 7 Sunday.
"""

import uuid
from datetime import UTC, date, datetime, time, timedelta

from fastapi import APIRouter, HTTPException, Query, status
from pydantic import BaseModel, Field, model_validator
from sqlalchemy import select

from attendanz.classes import enrolled_courses, get_class, require_course_runner
from attendanz.deps import DB, AppClock, CurrentUser
from attendanz.models import (
    ClassRoleRow,
    ClassSession,
    Course,
    Lecture,
    TimetableSlot,
    UserRole,
)
from attendanz.prepared import retire
from attendanz.timetable import at_wat, sync_lectures, today_wat

router = APIRouter(tags=["timetable"])

MAX_SLOTS_PER_COURSE = 20
MAX_DAYS = 31


class SlotIn(BaseModel):
    weekday: int = Field(ge=1, le=7)
    start: time
    end: time
    venue: str | None = Field(default=None, max_length=100)

    @model_validator(mode="after")
    def _order(self) -> "SlotIn":
        if self.end <= self.start:
            raise ValueError("end must be after start")
        return self


class SlotOut(BaseModel):
    id: uuid.UUID
    course_id: uuid.UUID
    weekday: int
    start: time
    end: time
    venue: str | None


class ExtraLectureIn(BaseModel):
    date: date
    start: time
    end: time
    venue: str | None = Field(default=None, max_length=100)

    @model_validator(mode="after")
    def _order(self) -> "ExtraLectureIn":
        if self.end <= self.start:
            raise ValueError("end must be after start")
        return self


class LectureOut(BaseModel):
    id: uuid.UUID
    course_id: uuid.UUID
    course_code: str
    course_title: str
    date: date
    starts_at: datetime
    ends_at: datetime
    venue: str | None
    extra: bool
    cancelled: bool
    session_id: uuid.UUID | None  # the latest session started for it
    live: bool
    runs: bool
    takes: bool


def _slot_out(s: TimetableSlot) -> SlotOut:
    return SlotOut(
        id=s.id,
        course_id=s.course_id,
        weekday=s.weekday,
        start=s.start_time,
        end=s.end_time,
        venue=_venue(s.venue),
    )


def _venue(v: str | None) -> str | None:
    return " ".join(v.split()) or None if v else None


def _resync(db: DB, course: Course, now: datetime) -> None:
    sync_lectures(db, course, get_class(db, course.class_id), now)


def _get_slot(db: DB, slot_id: uuid.UUID) -> TimetableSlot:
    slot = db.get(TimetableSlot, slot_id)
    if slot is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "slot not found")
    return slot


def _get_lecture(db: DB, lecture_id: uuid.UUID) -> Lecture:
    lecture = db.get(Lecture, lecture_id)
    if lecture is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "lecture not found")
    return lecture


@router.get("/courses/{course_id}/slots")
def list_slots(course_id: uuid.UUID, user: CurrentUser, db: DB) -> list[SlotOut]:
    require_course_runner(db, course_id, user)
    slots = db.scalars(
        select(TimetableSlot)
        .where(TimetableSlot.course_id == course_id)
        .order_by(TimetableSlot.weekday, TimetableSlot.start_time)
    )
    return [_slot_out(s) for s in slots]


@router.post("/courses/{course_id}/slots", status_code=status.HTTP_201_CREATED)
def add_slot(
    course_id: uuid.UUID, body: SlotIn, user: CurrentUser, db: DB, clock: AppClock
) -> SlotOut:
    course = require_course_runner(db, course_id, user)
    count = len(
        db.scalars(select(TimetableSlot.id).where(TimetableSlot.course_id == course_id)).all()
    )
    if count >= MAX_SLOTS_PER_COURSE:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "too many weekly slots for one course")
    slot = TimetableSlot(
        course_id=course_id,
        weekday=body.weekday,
        start_time=body.start,
        end_time=body.end,
        venue=_venue(body.venue),
    )
    db.add(slot)
    db.flush()
    _resync(db, course, clock.now())
    db.commit()
    return _slot_out(slot)


@router.patch("/slots/{slot_id}")
def update_slot(
    slot_id: uuid.UUID, body: SlotIn, user: CurrentUser, db: DB, clock: AppClock
) -> SlotOut:
    """Change a slot. Future lectures move with it and keep their cancellations."""
    slot = _get_slot(db, slot_id)
    course = require_course_runner(db, slot.course_id, user)
    slot.weekday, slot.start_time, slot.end_time = body.weekday, body.start, body.end
    slot.venue = _venue(body.venue)
    db.flush()
    _resync(db, course, clock.now())
    db.commit()
    return _slot_out(slot)


@router.delete("/slots/{slot_id}", status_code=204)
def delete_slot(slot_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock) -> None:
    slot = _get_slot(db, slot_id)
    course = require_course_runner(db, slot.course_id, user)
    db.delete(slot)
    db.flush()
    _resync(db, course, clock.now())
    db.commit()


@router.post("/courses/{course_id}/lectures", status_code=status.HTTP_201_CREATED)
def add_extra_lecture(
    course_id: uuid.UUID, body: ExtraLectureIn, user: CurrentUser, db: DB, clock: AppClock
) -> LectureOut:
    """A one-off lecture, e.g. a make-up class."""
    course = require_course_runner(db, course_id, user)
    if body.date < today_wat(clock.now()):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "that date has passed")
    lecture = Lecture(
        course_id=course_id,
        slot_id=None,
        extra=True,
        date=body.date,
        starts_at=at_wat(body.date, body.start),
        ends_at=at_wat(body.date, body.end),
        venue=_venue(body.venue),
    )
    db.add(lecture)
    db.commit()
    return _lecture_out(db, lecture, course, clock.now(), runs=True, takes=False)


@router.post("/lectures/{lecture_id}/cancel")
def cancel_lecture(lecture_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock) -> LectureOut:
    lecture = _get_lecture(db, lecture_id)
    course = require_course_runner(db, lecture.course_id, user)
    if _latest_session(db, lecture) is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "attendance was already taken for it")
    if lecture.cancelled_at is None:
        lecture.cancelled_at = clock.now()
        retire(db, clock.now(), lecture_ids=[lecture.id])
    db.commit()
    return _lecture_out(db, lecture, course, clock.now(), runs=True, takes=False)


@router.post("/lectures/{lecture_id}/restore")
def restore_lecture(
    lecture_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock
) -> LectureOut:
    lecture = _get_lecture(db, lecture_id)
    course = require_course_runner(db, lecture.course_id, user)
    lecture.cancelled_at = None
    db.commit()
    return _lecture_out(db, lecture, course, clock.now(), runs=True, takes=False)


@router.get("/lectures")
def my_lectures(
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    start: date | None = None,
    days: int = Query(default=7, ge=1, le=MAX_DAYS),
) -> list[LectureOut]:
    """Lectures of courses I take or run, from `start` (default: today, WAT)."""
    now = clock.now()
    first = start or today_wat(now)
    taken = set(db.scalars(enrolled_courses(user))) if user.role is UserRole.STUDENT else set()
    run = set(
        db.scalars(
            select(Course.id)
            .join(ClassRoleRow, ClassRoleRow.class_id == Course.class_id)
            .where(ClassRoleRow.user_id == user.id)
        )
    )
    rows = db.execute(
        select(Lecture, Course)
        .join(Course, Course.id == Lecture.course_id)
        .where(
            Lecture.course_id.in_(taken | run),
            Lecture.date >= first,
            Lecture.date < first + timedelta(days=days),
        )
        .order_by(Lecture.starts_at, Course.code)
    ).all()
    return [_lecture_out(db, lec, c, now, runs=c.id in run, takes=c.id in taken) for lec, c in rows]


def _latest_session(db: DB, lecture: Lecture) -> ClassSession | None:
    return db.scalar(
        select(ClassSession)
        .where(ClassSession.lecture_id == lecture.id, ClassSession.prepared.is_(False))
        .order_by(ClassSession.started_at.desc())
        .limit(1)
    )


def _lecture_out(
    db: DB, lec: Lecture, course: Course, now: datetime, *, runs: bool, takes: bool
) -> LectureOut:
    session = _latest_session(db, lec)
    return LectureOut(
        id=lec.id,
        course_id=course.id,
        course_code=course.code,
        course_title=course.title,
        date=lec.date,
        starts_at=lec.starts_at.astimezone(UTC),
        ends_at=lec.ends_at.astimezone(UTC),
        venue=lec.venue,
        extra=lec.extra,
        cancelled=lec.cancelled_at is not None,
        session_id=session.id if session else None,
        live=session is not None and session.is_live(now),
        runs=runs,
        takes=takes,
    )
