"""Classes, who takes which course, and who may run them (ADR 0013).

- A class is one department and entry year (EEG 2025). Every student whose school email
  says EEG + 2025 is a member, automatically.
- A course belongs to a class. Its students are the class members, minus those excluded
  (electives), plus extras from other classes (carry-overs).
- The class rep and assistant reps run the class's courses. Admins may too.
"""

import uuid

from fastapi import HTTPException, status
from sqlalchemy import Exists, Select, and_, exists, or_, select
from sqlalchemy.orm import Session

from attendanz.models import (
    ClassRole,
    ClassRoleRow,
    Course,
    CourseStudent,
    CourseStudentKind,
    SchoolClass,
    User,
    UserRole,
)


def class_of(db: Session, user: User) -> SchoolClass | None:
    """The class the student belongs to (by email), if its rep has set it up."""
    if user.dept is None or user.entry_year is None:
        return None
    return db.scalar(
        select(SchoolClass).where(
            SchoolClass.dept == user.dept, SchoolClass.entry_year == user.entry_year
        )
    )


def role_in(db: Session, class_id: uuid.UUID, user: User) -> ClassRole | None:
    row = db.get(ClassRoleRow, (class_id, user.id))
    return row.role if row else None


def is_member(klass: SchoolClass, user: User) -> bool:
    return (
        user.role is UserRole.STUDENT
        and user.dept == klass.dept
        and user.entry_year == klass.entry_year
    )


def get_class(db: Session, class_id: uuid.UUID) -> SchoolClass:
    klass = db.get(SchoolClass, class_id)
    if klass is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "class not found")
    return klass


def get_course(db: Session, course_id: uuid.UUID) -> Course:
    course = db.get(Course, course_id)
    if course is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "course not found")
    return course


def require_class_runner(db: Session, class_id: uuid.UUID, user: User) -> ClassRole | None:
    """Rep or assistant of the class (admins pass, with no role)."""
    get_class(db, class_id)
    role = role_in(db, class_id, user)
    if role is not None:
        return role
    if user.role is UserRole.ADMIN:
        return None
    raise HTTPException(status.HTTP_403_FORBIDDEN, "only the class rep or an assistant can do this")


def require_rep(db: Session, class_id: uuid.UUID, user: User) -> None:
    get_class(db, class_id)
    if role_in(db, class_id, user) is not ClassRole.REP and user.role is not UserRole.ADMIN:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "only the class rep can do this")


def require_course_runner(db: Session, course_id: uuid.UUID, user: User) -> Course:
    course = get_course(db, course_id)
    require_class_runner(db, course.class_id, user)
    return course


def _change(kind: CourseStudentKind, user_id: uuid.UUID) -> Exists:
    return exists().where(
        CourseStudent.course_id == Course.id,
        CourseStudent.user_id == user_id,
        CourseStudent.kind == kind,
    )


def enrolled_courses(user: User) -> Select[uuid.UUID]:
    """Ids of the courses this student takes."""
    in_class = and_(
        SchoolClass.dept == user.dept,
        SchoolClass.entry_year == user.entry_year,
        ~_change(CourseStudentKind.EXCLUDED, user.id),
    )
    return (
        select(Course.id)
        .join(SchoolClass, SchoolClass.id == Course.class_id)
        .where(or_(in_class, _change(CourseStudentKind.EXTRA, user.id)))
    )


def takes_course(db: Session, course: Course, user: User) -> bool:
    if user.role is not UserRole.STUDENT:
        return False
    return db.scalar(enrolled_courses(user).where(Course.id == course.id)) is not None


def course_students(db: Session, course: Course) -> list[tuple[User, str]]:
    """Everyone taking the course, each with "class" or "extra"."""
    klass = db.get(SchoolClass, course.class_id)
    assert klass is not None  # noqa: S101 (foreign key)
    changes = {
        c.user_id: c.kind
        for c in db.scalars(select(CourseStudent).where(CourseStudent.course_id == course.id))
    }
    members = db.scalars(
        select(User).where(
            User.role == UserRole.STUDENT,
            User.dept == klass.dept,
            User.entry_year == klass.entry_year,
        )
    ).all()
    out = [(u, "class") for u in members if changes.get(u.id) is not CourseStudentKind.EXCLUDED]
    extra_ids = [uid for uid, k in changes.items() if k is CourseStudentKind.EXTRA]
    if extra_ids:
        out += [(u, "extra") for u in db.scalars(select(User).where(User.id.in_(extra_ids)))]
    return sorted(out, key=lambda r: (r[0].matric_no or "", r[0].email))
