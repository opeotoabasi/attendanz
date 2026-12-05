"""Courses, membership and class-rep confirmation (ADR 0003).

- A student who creates a course becomes its class rep, unconfirmed.
- A staff member who creates a course becomes its lecturer.
- The class rep invites the lecturer by staff email; the lecturer accepts, then confirms
  (or removes) the class rep.
"""

import uuid
from datetime import datetime

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from attendanz.config import Settings
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser
from attendanz.identity import UnrecognisedEmail, classify_email
from attendanz.models import (
    Course,
    CourseInvite,
    CourseMember,
    MemberRole,
    User,
    UserRole,
)

router = APIRouter(tags=["courses"])

RUNNERS = (MemberRole.LECTURER, MemberRole.CLASS_REP)


# --- permission helpers (also used by the sessions router) ---------------------------------


def get_course(db: Session, course_id: uuid.UUID) -> Course:
    course = db.get(Course, course_id)
    if course is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "course not found")
    return course


def membership(db: Session, course_id: uuid.UUID, user: User) -> CourseMember | None:
    return db.get(CourseMember, (course_id, user.id))


def require_runner(db: Session, course_id: uuid.UUID, user: User) -> CourseMember | None:
    """Lecturer or class rep of the course (admins pass, with no membership)."""
    get_course(db, course_id)
    m = membership(db, course_id, user)
    if m is not None and m.role in RUNNERS:
        return m
    if user.role is UserRole.ADMIN:
        return None
    raise HTTPException(status.HTTP_403_FORBIDDEN, "only the lecturer or class rep can do this")


def require_lecturer(db: Session, course_id: uuid.UUID, user: User) -> None:
    get_course(db, course_id)
    m = membership(db, course_id, user)
    if (m is None or m.role is not MemberRole.LECTURER) and user.role is not UserRole.ADMIN:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "only the lecturer can do this")


def _classify(email: str, settings: Settings, kind: str) -> str:
    try:
        identity = classify_email(email, settings)
    except UnrecognisedEmail:
        identity = None
    if identity is None or identity.kind != kind:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, f"not a {kind} school email: {email}")
    return identity.email


def _student_by_email(db: Session, settings: Settings, email: str, name: str | None) -> User:
    """Find the student, or create a placeholder account (completed at first sign-in)."""
    identity = classify_email(email, settings)
    user = db.scalar(select(User).where(User.email == identity.email))
    if user is None:
        user = User(
            email=identity.email,
            matric_no=identity.matric_no,
            name=name or identity.name_hint,
            role=UserRole.STUDENT,
        )
        db.add(user)
        db.flush()
    elif name and not user.name:
        user.name = name
    return user


# --- schemas -------------------------------------------------------------------------------


class CourseIn(BaseModel):
    code: str = Field(min_length=2, max_length=32)
    title: str = Field(min_length=1, max_length=200)


class CourseOut(BaseModel):
    id: uuid.UUID
    code: str
    title: str
    my_role: MemberRole | None
    confirmed: bool | None = None


class EmailIn(BaseModel):
    email: str = Field(max_length=320)


class StudentIn(BaseModel):
    email: str = Field(max_length=320)
    name: str | None = Field(default=None, max_length=200)


class EnrolIn(BaseModel):
    students: list[StudentIn] = Field(min_length=1, max_length=1000)


class EnrolOut(BaseModel):
    added: int
    already_enrolled: int
    invalid_emails: list[str]


class InviteOut(BaseModel):
    course_id: uuid.UUID
    course_code: str
    course_title: str
    created_at: datetime


class MemberOut(BaseModel):
    user_id: uuid.UUID
    email: str
    matric_no: str | None
    name: str | None
    role: MemberRole
    confirmed: bool


# --- routes --------------------------------------------------------------------------------


@router.post("/courses", status_code=status.HTTP_201_CREATED)
def create_course(body: CourseIn, user: CurrentUser, db: DB) -> CourseOut:
    course = Course(code=body.code.strip().upper(), title=body.title.strip(), created_by=user.id)
    db.add(course)
    db.flush()
    if user.role is UserRole.STUDENT:
        m = CourseMember(
            course_id=course.id, user_id=user.id, role=MemberRole.CLASS_REP, confirmed=False
        )
    else:
        m = CourseMember(
            course_id=course.id, user_id=user.id, role=MemberRole.LECTURER, confirmed=True
        )
    db.add(m)
    db.commit()
    return CourseOut(
        id=course.id, code=course.code, title=course.title, my_role=m.role, confirmed=m.confirmed
    )


@router.get("/courses")
def my_courses(user: CurrentUser, db: DB) -> list[CourseOut]:
    rows = db.execute(
        select(Course, CourseMember)
        .join(CourseMember, CourseMember.course_id == Course.id)
        .where(CourseMember.user_id == user.id)
        .order_by(Course.code)
    ).all()
    return [
        CourseOut(id=c.id, code=c.code, title=c.title, my_role=m.role, confirmed=m.confirmed)
        for c, m in rows
    ]


@router.get("/courses/{course_id}/members")
def list_members(course_id: uuid.UUID, user: CurrentUser, db: DB) -> list[MemberOut]:
    require_runner(db, course_id, user)
    rows = db.execute(
        select(User, CourseMember)
        .join(CourseMember, CourseMember.user_id == User.id)
        .where(CourseMember.course_id == course_id)
        .order_by(CourseMember.role, User.matric_no, User.email)
    ).all()
    return [
        MemberOut(
            user_id=u.id,
            email=u.email,
            matric_no=u.matric_no,
            name=u.name,
            role=m.role,
            confirmed=m.confirmed,
        )
        for u, m in rows
    ]


@router.post("/courses/{course_id}/enrolments")
def enrol_students(
    course_id: uuid.UUID, body: EnrolIn, user: CurrentUser, db: DB, settings: AppSettings
) -> EnrolOut:
    require_runner(db, course_id, user)
    added = already = 0
    invalid: list[str] = []
    for s in body.students:
        try:
            student = _student_by_email(db, settings, s.email, s.name)
        except UnrecognisedEmail:
            invalid.append(s.email)
            continue
        if student.role is not UserRole.STUDENT:
            invalid.append(s.email)
            continue
        if db.get(CourseMember, (course_id, student.id)) is not None:
            already += 1
            continue
        db.add(CourseMember(course_id=course_id, user_id=student.id, role=MemberRole.STUDENT))
        db.flush()
        added += 1
    db.commit()
    return EnrolOut(added=added, already_enrolled=already, invalid_emails=invalid)


@router.post("/courses/{course_id}/lecturer-invites", status_code=status.HTTP_201_CREATED)
def invite_lecturer(
    course_id: uuid.UUID, body: EmailIn, user: CurrentUser, db: DB, settings: AppSettings
) -> dict[str, str]:
    require_runner(db, course_id, user)
    email = _classify(body.email, settings, "staff")
    exists = db.scalar(
        select(CourseInvite).where(CourseInvite.course_id == course_id, CourseInvite.email == email)
    )
    if exists is None:
        db.add(CourseInvite(course_id=course_id, email=email, invited_by=user.id))
        db.commit()
    return {"status": "invited"}


@router.get("/invites")
def my_invites(user: CurrentUser, db: DB) -> list[InviteOut]:
    rows = db.execute(
        select(CourseInvite, Course)
        .join(Course, Course.id == CourseInvite.course_id)
        .where(CourseInvite.email == user.email, CourseInvite.accepted_at.is_(None))
    ).all()
    return [
        InviteOut(course_id=c.id, course_code=c.code, course_title=c.title, created_at=i.created_at)
        for i, c in rows
    ]


@router.post("/courses/{course_id}/accept-invite")
def accept_invite(course_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock) -> CourseOut:
    if user.role is not UserRole.STAFF:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "only staff can be lecturers")
    invite = db.scalar(
        select(CourseInvite).where(
            CourseInvite.course_id == course_id,
            CourseInvite.email == user.email,
            CourseInvite.accepted_at.is_(None),
        )
    )
    if invite is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no pending invite for this course")
    course = get_course(db, course_id)
    invite.accepted_at = clock.now()
    m = membership(db, course_id, user)
    if m is None:
        m = CourseMember(course_id=course_id, user_id=user.id, role=MemberRole.LECTURER)
        db.add(m)
    db.commit()
    return CourseOut(
        id=course.id, code=course.code, title=course.title, my_role=m.role, confirmed=True
    )


@router.post("/courses/{course_id}/class-reps")
def appoint_class_rep(
    course_id: uuid.UUID, body: EmailIn, user: CurrentUser, db: DB, settings: AppSettings
) -> MemberOut:
    """Lecturer appoints (or confirms) a class rep. Confirmed immediately."""
    require_lecturer(db, course_id, user)
    try:
        student = _student_by_email(db, settings, body.email, None)
    except UnrecognisedEmail:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "not a student school email") from None
    if student.role is not UserRole.STUDENT:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "not a student school email")
    m = db.get(CourseMember, (course_id, student.id))
    if m is None:
        m = CourseMember(course_id=course_id, user_id=student.id, role=MemberRole.CLASS_REP)
        db.add(m)
    m.role = MemberRole.CLASS_REP
    m.confirmed = True
    db.commit()
    return MemberOut(
        user_id=student.id,
        email=student.email,
        matric_no=student.matric_no,
        name=student.name,
        role=m.role,
        confirmed=m.confirmed,
    )


@router.delete("/courses/{course_id}/class-reps/{user_id}", status_code=204)
def remove_class_rep(course_id: uuid.UUID, user_id: uuid.UUID, user: CurrentUser, db: DB) -> None:
    """Lecturer removes a class rep. They stay enrolled as a student."""
    require_lecturer(db, course_id, user)
    m = db.get(CourseMember, (course_id, user_id))
    if m is None or m.role is not MemberRole.CLASS_REP:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "not a class rep of this course")
    m.role = MemberRole.STUDENT
    m.confirmed = True
    db.commit()
