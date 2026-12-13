"""The attendance register: who was present at a session or across a course, and its CSV."""

import csv
import io
import uuid
from dataclasses import dataclass
from typing import Literal

from sqlalchemy import exists, or_, select
from sqlalchemy.orm import Session

from attendanz.classes import course_students
from attendanz.models import Checkin, CheckinStatus, ClassSession, Course, User
from attendanz.timetable import WAT

State = Literal["present", "to_review", "not_accepted", "absent"]

_STATES: dict[CheckinStatus, State] = {
    CheckinStatus.ACCEPTED: "present",
    CheckinStatus.PENDING_REVIEW: "to_review",
    CheckinStatus.REJECTED: "not_accepted",
}


def state_of(checkin: Checkin | None) -> State:
    return "absent" if checkin is None else _STATES[checkin.status]


@dataclass(frozen=True)
class Entry:
    user: User
    checkin: Checkin | None

    @property
    def state(self) -> State:
        return state_of(self.checkin)


def held_sessions(db: Session, course: Course) -> list[ClassSession]:
    """Sessions that took place, oldest first: started by someone, or (a phone that started
    one with no internet and never reported it) checked in to."""
    return list(
        db.scalars(
            select(ClassSession)
            .where(
                ClassSession.course_id == course.id,
                or_(
                    ClassSession.prepared.is_(False),
                    exists().where(Checkin.session_id == ClassSession.id),
                ),
            )
            .order_by(ClassSession.started_at)
        )
    )


def register(
    db: Session, course: Course, sessions: list[ClassSession]
) -> tuple[list[User], dict[tuple[uuid.UUID, uuid.UUID], Checkin]]:
    """Everyone on the course (and anyone who checked in but has since left it), and their
    check-ins keyed by (session id, user id)."""
    checkins = {
        (c.session_id, c.user_id): c
        for c in db.scalars(select(Checkin).where(Checkin.session_id.in_([s.id for s in sessions])))
    }
    students = [u for u, _ in course_students(db, course)]
    known = {u.id for u in students}
    left = {user_id for _, user_id in checkins} - known
    if left:
        students += db.scalars(select(User).where(User.id.in_(left)))
    students.sort(key=lambda u: (u.matric_no or "", u.email))
    return students, checkins


def session_entries(db: Session, course: Course, session: ClassSession) -> list[Entry]:
    students, checkins = register(db, course, [session])
    return [Entry(u, checkins.get((session.id, u.id))) for u in students]


def safe_cell(value: str) -> str:
    """Spreadsheets run cells that start like a formula; students choose their own names."""
    return "'" + value if value[:1] in ("=", "+", "-", "@", "\t", "\r") else value


def _csv(rows: list[list[str]]) -> str:
    out = io.StringIO()
    writer = csv.writer(out)
    writer.writerows([safe_cell(c) for c in row] for row in rows)
    return "\ufeff" + out.getvalue()  # the mark tells Excel the file is UTF-8


def session_label(session: ClassSession) -> str:
    return session.started_at.astimezone(WAT).strftime("%Y-%m-%d %H:%M")


def _mark_words(c: Checkin) -> str:
    return (c.mark_reason or "") + (f": {c.mark_note}" if c.mark_note else "")


def session_csv(db: Session, course: Course, session: ClassSession) -> str:
    rows = [
        [
            "matric_no",
            "name",
            "email",
            "state",
            "checked_in_at",
            "review_reasons",
            "marked_by_hand",
        ]
    ]
    for e in session_entries(db, course, session):
        c = e.checkin
        rows.append(
            [
                e.user.matric_no or "",
                e.user.name or "",
                e.user.email,
                e.state,
                "" if c is None else c.received_at.astimezone(WAT).strftime("%Y-%m-%d %H:%M:%S"),
                "" if c is None else " ".join(c.flags),
                "" if c is None or c.mark_reason is None else _mark_words(c),
            ]
        )
    return _csv(rows)


def course_csv(db: Session, course: Course) -> str:
    """One row a student, one column a session, then totals."""
    sessions = held_sessions(db, course)
    students, checkins = register(db, course, sessions)
    labels = [session_label(s) for s in sessions]
    rows = [["matric_no", "name", "email", *labels, "present", "to_review", "sessions"]]
    for u in students:
        states = [Entry(u, checkins.get((s.id, u.id))).state for s in sessions]
        rows.append(
            [
                u.matric_no or "",
                u.name or "",
                u.email,
                *states,
                str(states.count("present")),
                str(states.count("to_review")),
                str(len(sessions)),
            ]
        )
    return _csv(rows)
