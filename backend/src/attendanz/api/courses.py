"""Courses of a class, and who takes them (ADR 0013).

Every member of the class takes its courses by default. The rep or an assistant can add
students from other classes (carry-overs) and remove class members (electives).
"""

import uuid

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from attendanz.classes import (
    course_students,
    enrolled_courses,
    get_class,
    is_member,
    require_class_runner,
    require_course_runner,
)
from attendanz.config import Settings
from attendanz.demo import DEPT as DEMO_DEPT
from attendanz.deps import DB, AppSettings, CurrentUser
from attendanz.identity import UnrecognisedEmail, classify_email, normalise_email
from attendanz.models import (
    ClassRoleRow,
    Course,
    CourseStudent,
    CourseStudentKind,
    SchoolClass,
    User,
    UserRole,
)

router = APIRouter(tags=["courses"])


def student_by_email(db: Session, settings: Settings, email: str, name: str | None) -> User:
    """Find the student, or create a placeholder account (completed at first sign-in).
    Raises UnrecognisedEmail for anything but a student school email."""
    # An approved account with no school email is added by its address too (ADR 0027).
    known = db.scalar(select(User).where(User.email == normalise_email(email)))
    # Demo people stay in their demo class (ADR 0031).
    if known is not None and known.dept not in (None, DEMO_DEPT) and known.role is UserRole.STUDENT:
        return known
    identity = classify_email(email, settings)
    if identity.kind != "student":
        raise UnrecognisedEmail("not a student email")
    user = db.scalar(select(User).where(User.email == identity.email))
    if user is None:
        user = User(
            email=identity.email,
            matric_no=identity.matric_no,
            name=name or identity.name_hint,
            dept=identity.dept,
            entry_year=identity.entry_year,
            role=UserRole.STUDENT,
        )
        db.add(user)
        db.flush()
    elif name and not user.name:
        user.name = name
    return user


class CourseIn(BaseModel):
    code: str = Field(min_length=2, max_length=32)
    title: str = Field(min_length=1, max_length=200)


class CourseUpdateIn(BaseModel):
    code: str | None = Field(default=None, min_length=2, max_length=32)
    title: str | None = Field(default=None, min_length=1, max_length=200)


class CourseOut(BaseModel):
    id: uuid.UUID
    code: str
    title: str
    class_id: uuid.UUID
    class_name: str
    runs: bool  # the caller is the class rep or an assistant
    takes: bool  # the caller is one of its students


class StudentIn(BaseModel):
    email: str = Field(max_length=320)
    name: str | None = Field(default=None, max_length=200)


class StudentsIn(BaseModel):
    students: list[StudentIn] = Field(min_length=1, max_length=1000)


class StudentsOut(BaseModel):
    added: int
    already_taking: int
    invalid_emails: list[str]


class CourseStudentOut(BaseModel):
    user_id: uuid.UUID
    email: str
    matric_no: str | None
    name: str | None
    source: str  # "class" or "extra"
    signed_up: bool


def _out(c: Course, klass: SchoolClass, runs: bool, takes: bool) -> CourseOut:
    return CourseOut(
        id=c.id,
        code=c.code,
        title=c.title,
        class_id=klass.id,
        class_name=klass.name,
        runs=runs,
        takes=takes,
    )


def _duplicate() -> HTTPException:
    return HTTPException(status.HTTP_409_CONFLICT, "this class already has a course with that code")


@router.post("/classes/{class_id}/courses", status_code=status.HTTP_201_CREATED)
def create_course(class_id: uuid.UUID, body: CourseIn, user: CurrentUser, db: DB) -> CourseOut:
    require_class_runner(db, class_id, user)
    klass = get_class(db, class_id)
    course = Course(
        class_id=class_id,
        code=body.code.strip().upper(),
        title=body.title.strip(),
        created_by=user.id,
    )
    db.add(course)
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        raise _duplicate() from None
    return _out(course, klass, runs=True, takes=is_member(klass, user))


@router.get("/courses")
def my_courses(user: CurrentUser, db: DB) -> list[CourseOut]:
    """Courses the caller takes, and courses of classes the caller runs."""
    run_classes = select(ClassRoleRow.class_id).where(ClassRoleRow.user_id == user.id)
    taken = set(db.scalars(enrolled_courses(user))) if user.role is UserRole.STUDENT else set()
    rows = db.execute(
        select(Course, SchoolClass)
        .join(SchoolClass, SchoolClass.id == Course.class_id)
        .where((Course.id.in_(taken)) | (Course.class_id.in_(run_classes)))
        .order_by(Course.code)
    ).all()
    running = set(db.scalars(run_classes))
    return [_out(c, k, runs=k.id in running, takes=c.id in taken) for c, k in rows]


@router.patch("/courses/{course_id}")
def update_course(
    course_id: uuid.UUID, body: CourseUpdateIn, user: CurrentUser, db: DB
) -> CourseOut:
    course = require_course_runner(db, course_id, user)
    if body.code is not None:
        course.code = body.code.strip().upper()
    if body.title is not None:
        course.title = body.title.strip()
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        raise _duplicate() from None
    klass = get_class(db, course.class_id)
    takes = user.role is UserRole.STUDENT and course.id in set(db.scalars(enrolled_courses(user)))
    return _out(course, klass, runs=True, takes=takes)


@router.get("/courses/{course_id}/students")
def list_course_students(course_id: uuid.UUID, user: CurrentUser, db: DB) -> list[CourseStudentOut]:
    course = require_course_runner(db, course_id, user)
    return [
        CourseStudentOut(
            user_id=u.id,
            email=u.email,
            matric_no=u.matric_no,
            name=u.name,
            source=source,
            signed_up=u.consent_at is not None,
        )
        for u, source in course_students(db, course)
    ]


@router.post("/courses/{course_id}/students")
def add_course_students(
    course_id: uuid.UUID, body: StudentsIn, user: CurrentUser, db: DB, settings: AppSettings
) -> StudentsOut:
    """Add carry-overs from other classes, or take back class members removed earlier."""
    course = require_course_runner(db, course_id, user)
    klass = get_class(db, course.class_id)
    # Adding by email is for real classes: a demo rep uses /demo/invite.
    if klass.dept == DEMO_DEPT:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "In the demo, use Add someone.")
    added = already = 0
    invalid: list[str] = []
    for s in body.students:
        try:
            student = student_by_email(db, settings, s.email, s.name)
        except UnrecognisedEmail:
            invalid.append(s.email)
            continue
        change = db.get(CourseStudent, (course_id, student.id))
        if is_member(klass, student):
            if change is not None and change.kind is CourseStudentKind.EXCLUDED:
                db.delete(change)
                added += 1
            else:
                already += 1
        elif change is None:
            db.add(
                CourseStudent(course_id=course_id, user_id=student.id, kind=CourseStudentKind.EXTRA)
            )
            added += 1
        else:
            already += 1
        db.flush()
    db.commit()
    return StudentsOut(added=added, already_taking=already, invalid_emails=invalid)


@router.delete("/courses/{course_id}/students/{user_id}", status_code=204)
def remove_course_student(
    course_id: uuid.UUID, user_id: uuid.UUID, user: CurrentUser, db: DB
) -> None:
    """Remove a carry-over, or mark a class member as not taking this course."""
    course = require_course_runner(db, course_id, user)
    klass = get_class(db, course.class_id)
    student = db.get(User, user_id)
    change = db.get(CourseStudent, (course_id, user_id))
    if student is not None and is_member(klass, student):
        if change is None:
            db.add(
                CourseStudent(course_id=course_id, user_id=user_id, kind=CourseStudentKind.EXCLUDED)
            )
    elif change is not None and change.kind is CourseStudentKind.EXTRA:
        db.delete(change)
    else:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "not a student of this course")
    db.commit()
