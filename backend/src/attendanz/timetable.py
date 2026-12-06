"""The timetable: weekly slots become planned lectures (ADR 0014).

Lectures are stored rows, generated for every slot's weekday between the class's semester
dates. Whenever a slot or the semester dates change, `sync_lectures` brings the *future*
lectures of the course in line:
- missing ones are added;
- ones no longer wanted are deleted, unless a session already used them;
- kept ones take the slot's current time and venue, and stay cancelled if they were.
Past lectures, extra lectures and lectures with a session are never touched.

All times are Nigerian time (WAT, UTC+1, no daylight saving).
"""

import uuid
from datetime import date, datetime, time, timedelta, timezone

from sqlalchemy import exists, select
from sqlalchemy.orm import Session

from attendanz.models import ClassSession, Course, Lecture, SchoolClass, TimetableSlot
from attendanz.prepared import retire

WAT = timezone(timedelta(hours=1), "WAT")


def today_wat(now: datetime) -> date:
    return now.astimezone(WAT).date()


def at_wat(d: date, t: time) -> datetime:
    return datetime.combine(d, t, tzinfo=WAT)


def _dates(slot: TimetableSlot, first: date, last: date) -> list[date]:
    d = first + timedelta(days=(slot.weekday - first.isoweekday()) % 7)
    out = []
    while d <= last:
        out.append(d)
        d += timedelta(days=7)
    return out


def sync_lectures(db: Session, course: Course, klass: SchoolClass, now: datetime) -> None:
    """Caller commits."""
    today = today_wat(now)
    # Sessions made ahead for the old times are replaced (ADR 0018): phones download new ones.
    retire(db, now, course_ids=[course.id])
    slots = list(db.scalars(select(TimetableSlot).where(TimetableSlot.course_id == course.id)))
    wanted: dict[tuple[uuid.UUID | None, date], TimetableSlot] = {}
    if klass.semester_start and klass.semester_end:
        first = max(klass.semester_start, today)
        for slot in slots:
            for d in _dates(slot, first, klass.semester_end):
                wanted[(slot.id, d)] = slot

    has_session = exists().where(
        ClassSession.lecture_id == Lecture.id, ClassSession.prepared.is_(False)
    )
    future = db.scalars(
        select(Lecture).where(
            Lecture.course_id == course.id,
            Lecture.extra.is_(False),
            Lecture.date >= today,
            ~has_session,
        )
    ).all()
    for lecture in future:
        key = (lecture.slot_id, lecture.date)
        match = wanted.pop(key) if key in wanted else None
        if match is None:
            db.delete(lecture)
        else:
            lecture.starts_at = at_wat(lecture.date, match.start_time)
            lecture.ends_at = at_wat(lecture.date, match.end_time)
            lecture.venue = match.venue
    db.flush()
    # Lectures that already had a session were kept above; do not plan them twice.
    used = {
        (slot_id, d)
        for slot_id, d in db.execute(
            select(Lecture.slot_id, Lecture.date).where(
                Lecture.course_id == course.id, Lecture.date >= today, has_session
            )
        )
    }
    for (slot_id, d), slot in wanted.items():
        if (slot_id, d) in used:
            continue
        db.add(
            Lecture(
                course_id=course.id,
                slot_id=slot_id,
                extra=False,
                date=d,
                starts_at=at_wat(d, slot.start_time),
                ends_at=at_wat(d, slot.end_time),
                venue=slot.venue,
            )
        )
    db.flush()


def sync_class(db: Session, klass: SchoolClass, now: datetime) -> None:
    for course in db.scalars(select(Course).where(Course.class_id == klass.id)):
        sync_lectures(db, course, klass, now)
