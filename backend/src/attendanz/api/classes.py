"""Classes, class reps and assistant reps (ADR 0013).

- POST /classes/claim with a rep code makes the caller the rep of their class.
- Every student whose email matches the class's department and year is a member.
- The rep appoints and removes assistant reps. Rep and assistants run the class.
"""

import logging
import uuid
from datetime import date, datetime, timedelta

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field, model_validator
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert

from attendanz import rep_codes
from attendanz.api.courses import student_by_email
from attendanz.classes import class_of, get_class, require_class_runner, require_rep, role_in
from attendanz.demo import DEPT as DEMO_DEPT
from attendanz.deps import DB, AppClock, AppSettings, CurrentUser, Student
from attendanz.identity import UnrecognisedEmail, classify_email
from attendanz.models import (
    Checkin,
    ClassRole,
    ClassRoleRow,
    Course,
    EnrolmentPhoto,
    JoinRequest,
    PhotoStatus,
    SchoolClass,
    User,
    UserRole,
)
from attendanz.prepared import retire
from attendanz.timetable import sync_class

log = logging.getLogger(__name__)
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
    join_requests: int  # waiting for the rep or an assistant; 0 to everyone else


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
        join_requests=len(_waiting(db, klass)) if role else 0,
    )


def _waiting(db: DB, klass: SchoolClass) -> list[tuple[JoinRequest, User]]:
    rows = db.execute(
        select(JoinRequest, User)
        .join(User, User.id == JoinRequest.user_id)
        .where(JoinRequest.matric_no.like(f"{klass.dept}/{klass.entry_year}/%"))
        .order_by(JoinRequest.created_at)
    )
    return [(r, u) for r, u in rows]


class JoinRequestOut(BaseModel):
    user_id: uuid.UUID
    name: str | None
    email: str
    matric_no: str
    asked_at: datetime
    school_email: bool
    has_photo: bool
    # Another account that has this matric number now; approving moves it to this one.
    held_by: str | None


class JoinDecisionIn(BaseModel):
    approve: bool


def _holder(db: DB, request: JoinRequest) -> User | None:
    return db.scalar(
        select(User).where(User.matric_no == request.matric_no, User.id != request.user_id)
    )


@router.get("/{class_id}/join-requests")
def join_requests(class_id: uuid.UUID, user: CurrentUser, db: DB) -> list[JoinRequestOut]:
    require_class_runner(db, class_id, user)
    out = []
    for r, u in _waiting(db, get_class(db, class_id)):
        holder = _holder(db, r)
        photo = db.get(EnrolmentPhoto, u.id)
        out.append(
            JoinRequestOut(
                user_id=u.id,
                name=u.name,
                email=u.email,
                matric_no=r.matric_no,
                asked_at=r.created_at,
                school_email=u.dept is not None,
                has_photo=photo is not None and photo.data_enc is not None,
                held_by=None if holder is None else holder.email,
            )
        )
    return out


@router.post("/{class_id}/join-requests/{user_id}", status_code=204)
def decide_join(
    class_id: uuid.UUID,
    user_id: uuid.UUID,
    body: JoinDecisionIn,
    user: CurrentUser,
    db: DB,
    clock: AppClock,
    settings: AppSettings,
) -> None:
    """Approving gives the account its matric number and class. Refusing deletes an account
    that has no school email, with its photo."""
    require_class_runner(db, class_id, user)
    klass = get_class(db, class_id)
    found = {u.id: (r, u) for r, u in _waiting(db, klass)}.get(user_id)
    if found is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no such request")
    if user_id == user.id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "someone else has to approve you")
    request, student = found
    school = student.dept is not None
    if body.approve:
        holder = _holder(db, request)
        if holder is not None:
            if holder.id == user.id:
                raise HTTPException(
                    status.HTTP_409_CONFLICT, "that matric number is yours: refuse this request"
                )
            try:
                classify_email(holder.email, settings)
            except UnrecognisedEmail:
                outside_holder = True  # nothing but a rep's word put them in the class
            else:
                outside_holder = False
            # The school's own email is stronger proof than anything typed.
            if not outside_holder and not school:
                raise HTTPException(
                    status.HTTP_409_CONFLICT,
                    "that number belongs to a school email account: refuse this request",
                )
            holder.matric_no = None
            if outside_holder:
                holder.dept = holder.entry_year = None
                role = db.get(ClassRoleRow, (class_id, holder.id))
                if role is not None:
                    db.delete(role)
            db.flush()
        student.matric_no = request.matric_no
        student.dept, student.entry_year = klass.dept, klass.entry_year
        photo = db.get(EnrolmentPhoto, student.id)
        if photo is not None and photo.status is PhotoStatus.PENDING:
            photo.status = PhotoStatus.APPROVED
            photo.decided_by = user.id
            photo.decided_at = clock.now()
        db.delete(request)
    elif school or db.scalar(select(Checkin.id).where(Checkin.user_id == student.id).limit(1)):
        db.delete(request)
    else:
        db.delete(student)  # takes the request, photo, tokens and phone with it
    db.commit()
    log.info(
        "join request %s student=%s by=%s",
        "approved" if body.approve else "refused",
        user_id,
        user.id,
    )


@router.post("/claim")
def claim_rep(
    body: ClaimIn, user: Student, db: DB, settings: AppSettings, clock: AppClock
) -> ClassOut:
    if user.dept == DEMO_DEPT:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "In the demo, use the Class rep switch.")
    try:
        klass = rep_codes.claim(db, settings, clock.now(), user, body.code)
    except rep_codes.TooManyTries as exc:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, str(exc)) from None
    except rep_codes.RepCodeError as exc:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, str(exc)) from None
    db.commit()
    return class_out(db, klass, user)


@router.post("/start")
def start_as_rep(user: Student, db: DB) -> ClassOut:
    """ "I am the class rep": whoever says so first runs their class (ADR 0028). The class is
    the one in their school email. A rep code still replaces them."""
    if user.dept is None or user.entry_year is None:
        raise HTTPException(status.HTTP_409_CONFLICT, "your account is not in a class yet")
    if user.dept == DEMO_DEPT:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "In the demo, use the Class rep switch.")
    db.execute(
        insert(SchoolClass)
        .values(
            id=uuid.uuid4(),
            dept=user.dept,
            entry_year=user.entry_year,
            name=f"{user.dept} {user.entry_year}",
        )
        .on_conflict_do_nothing(index_elements=[SchoolClass.dept, SchoolClass.entry_year])
    )
    klass = db.scalar(
        select(SchoolClass)
        .where(SchoolClass.dept == user.dept, SchoolClass.entry_year == user.entry_year)
        .with_for_update()  # two claims at once: the second sees the first
    )
    assert klass is not None  # noqa: S101 (just inserted)
    rep = db.scalar(
        select(User)
        .join(ClassRoleRow, ClassRoleRow.user_id == User.id)
        .where(ClassRoleRow.class_id == klass.id, ClassRoleRow.role == ClassRole.REP)
    )
    if rep is not None and rep.id != user.id:
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            f"{klass.name} already has a class rep: {rep.name or rep.email}",
        )
    mine = db.get(ClassRoleRow, (klass.id, user.id))
    if mine is None:
        db.add(ClassRoleRow(class_id=klass.id, user_id=user.id, role=ClassRole.REP))
    else:
        mine.role = ClassRole.REP
    db.commit()
    log.info("class rep self-declared class=%s user=%s", klass.id, user.id)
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
    if klass.dept == DEMO_DEPT:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "The demo class has no assistants.")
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
