"""Classes, class reps and assistant reps (ADR 0013).

- POST /classes/claim with a rep code makes the caller the rep of their class.
- Every student whose email matches the class's department and year is a member.
- The rep appoints and removes assistant reps. Rep and assistants run the class.
"""

import uuid
from datetime import date, timedelta

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field, model_validator
from sqlalchemy import select

from attendanz import rep_codes
from attendanz.api.courses import student_by_email
from attendanz.classes import class_of, get_class, require_class_runner, require_rep, role_in
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser, Student
from attendanz.identity import UnrecognisedEmail
from attendanz.models import ClassRole, ClassRoleRow, Course, SchoolClass, User, UserRole
from attendanz.prepared import retire
from attendanz.timetable import sync_class

router = APIRouter(prefix="/classes", tags=["classes"])

MAX_SEMESTER_DAYS = 240


class ClaimIn(BaseModel):
    code: str = Field(min_length=4, max_length=40)


class ClassOut(BaseModel):
    id: uuid.UUID
    dept: str
    entry_year: int
    name: str
    department_name: str | None
    semester_start: date | None
    semester_end: date | None
    my_role: str  # "rep", "assistant" or "member"
    rep_name: str | None


class ClassUpdateIn(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=100)
    # The full name of the department, for printed registers. Blank clears it.
    department_name: str | None = Field(default=None, max_length=150)
    # Both together: lectures are generated between them (ADR 0014).
    semester_start: date | None = None
    semester_end: date | None = None

    @model_validator(mode="after")
    def _semester(self) -> "ClassUpdateIn":
        a, b = self.semester_start, self.semester_end
        if (a is None) != (b is None):
            raise ValueError("give both semester_start and semester_end")
        if a and b and not (a <= b <= a + timedelta(days=MAX_SEMESTER_DAYS)):
            raise ValueError(
                f"the semester must end after it starts, within {MAX_SEMESTER_DAYS} days"
            )
        return self


class EmailIn(BaseModel):
    email: str = Field(max_length=320)


class MemberOut(BaseModel):
    user_id: uuid.UUID
    email: str
    matric_no: str | None
    name: str | None
    role: str  # "rep", "assistant" or "member"
    signed_up: bool  # False: added by email, has not signed in yet


def class_out(db: DB, klass: SchoolClass, user: User) -> ClassOut:
    rep = db.scalar(
        select(User)
        .join(ClassRoleRow, ClassRoleRow.user_id == User.id)
        .where(ClassRoleRow.class_id == klass.id, ClassRoleRow.role == ClassRole.REP)
    )
    role = role_in(db, klass.id, user)
    return ClassOut(
        id=klass.id,
        dept=klass.dept,
        entry_year=klass.entry_year,
        name=klass.name,
        department_name=klass.department_name,
        semester_start=klass.semester_start,
        semester_end=klass.semester_end,
        my_role=role.value if role else "member",
        rep_name=(rep.name or rep.email) if rep else None,
    )


@router.post("/claim")
def claim_rep(
    body: ClaimIn, user: Student, db: DB, settings: AppSettings, clock: AppClock
) -> ClassOut:
    try:
        klass = rep_codes.claim(db, settings, clock.now(), user, body.code)
    except rep_codes.TooManyTries as exc:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, str(exc)) from None
    except rep_codes.RepCodeError as exc:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, str(exc)) from None
    db.commit()
    return class_out(db, klass, user)


@router.get("/mine")
def my_class(user: Student, db: DB) -> ClassOut:
    klass = class_of(db, user)
    if klass is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "your class rep has not set up your class")
    return class_out(db, klass, user)


@router.patch("/{class_id}")
def update_class(
    class_id: uuid.UUID, body: ClassUpdateIn, user: CurrentUser, db: DB, clock: AppClock
) -> ClassOut:
    require_class_runner(db, class_id, user)
    klass = get_class(db, class_id)
    if body.name is not None:
        name = " ".join(body.name.split())
        if not name:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "name must not be blank")
        klass.name = name
    if "department_name" in body.model_fields_set:
        klass.department_name = " ".join((body.department_name or "").split()) or None
    if body.semester_start is not None:
        klass.semester_start, klass.semester_end = body.semester_start, body.semester_end
        db.flush()
        sync_class(db, klass, clock.now())
    db.commit()
    return class_out(db, klass, user)


@router.get("/{class_id}/members")
def class_members(class_id: uuid.UUID, user: CurrentUser, db: DB) -> list[MemberOut]:
    require_class_runner(db, class_id, user)
    klass = get_class(db, class_id)
    roles = {
        r.user_id: r.role
        for r in db.scalars(select(ClassRoleRow).where(ClassRoleRow.class_id == class_id))
    }
    members = db.scalars(
        select(User)
        .where(
            User.role == UserRole.STUDENT,
            User.dept == klass.dept,
            User.entry_year == klass.entry_year,
        )
        .order_by(User.matric_no, User.email)
    )
    return [
        MemberOut(
            user_id=u.id,
            email=u.email,
            matric_no=u.matric_no,
            name=u.name,
            role=roles[u.id].value if u.id in roles else "member",
            signed_up=u.consent_at is not None,
        )
        for u in members
    ]


@router.post("/{class_id}/assistants")
def add_assistant(
    class_id: uuid.UUID, body: EmailIn, user: CurrentUser, db: DB, settings: AppSettings
) -> MemberOut:
    require_rep(db, class_id, user)
    klass = get_class(db, class_id)
    try:
        student = student_by_email(db, settings, body.email, None)
    except UnrecognisedEmail:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "not a student school email") from None
    if (student.dept, student.entry_year) != (klass.dept, klass.entry_year):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "that student is not in this class")
    row = db.get(ClassRoleRow, (class_id, student.id))
    if row is None:
        row = ClassRoleRow(class_id=class_id, user_id=student.id, role=ClassRole.ASSISTANT)
        db.add(row)
    elif row.role is ClassRole.REP:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "that is the class rep")
    db.commit()
    return MemberOut(
        user_id=student.id,
        email=student.email,
        matric_no=student.matric_no,
        name=student.name,
        role=ClassRole.ASSISTANT.value,
        signed_up=student.consent_at is not None,
    )


@router.delete("/{class_id}/assistants/{user_id}", status_code=204)
def remove_assistant(
    class_id: uuid.UUID, user_id: uuid.UUID, user: CurrentUser, db: DB, clock: AppClock
) -> None:
    require_rep(db, class_id, user)
    row = db.get(ClassRoleRow, (class_id, user_id))
    if row is None or row.role is not ClassRole.ASSISTANT:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "not an assistant of this class")
    db.delete(row)
    # Their phone may hold secrets of sessions made ahead: replace them (ADR 0018).
    retire(
        db,
        clock.now(),
        course_ids=db.scalars(select(Course.id).where(Course.class_id == class_id)).all(),
    )
    db.commit()
