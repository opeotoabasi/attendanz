"""Enrolment photos (ADR 0020): taken by the student, approved by their class rep or an
assistant, seen only by the student and the people who review them."""

import logging
import uuid
from datetime import datetime
from typing import Literal

from fastapi import APIRouter, HTTPException, Response, status
from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.orm import Session

from attendanz.classes import class_of, enrolled_courses, role_in
from attendanz.demo import is_demo
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, CurrentUser, Student
from attendanz.identity import parse_matric
from attendanz.models import (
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
from attendanz.selfies import decode_jpeg, photo_aad

log = logging.getLogger(__name__)
router = APIRouter(tags=["photos"])


class PhotoIn(BaseModel):
    photo: str  # base64 JPEG


class PhotoStateOut(BaseModel):
    status: Literal["none", "pending", "approved", "rejected"]
    submitted_at: datetime | None = None


class PendingPhotoOut(BaseModel):
    user_id: uuid.UUID
    name: str | None
    matric_no: str | None
    email: str
    submitted_at: datetime


class DecisionIn(BaseModel):
    approve: bool


def jpeg_response(data: bytes) -> Response:
    # Faces must not linger in any cache on the way.
    return Response(data, media_type="image/jpeg", headers={"Cache-Control": "no-store"})


def may_see_photo(db: Session, viewer: User, student: User) -> bool:
    """The student, their class's rep and assistants, and those of any course they take."""
    if viewer.id == student.id:
        return True
    klass = class_of(db, student)
    if klass is not None and role_in(db, klass.id, viewer) is not None:
        return True
    asked = db.get(JoinRequest, student.id)  # waiting to join: that class's rep looks
    if asked is not None:
        _, dept, year = parse_matric(asked.matric_no)
        wanted = db.scalar(
            select(SchoolClass.id).where(SchoolClass.dept == dept, SchoolClass.entry_year == year)
        )
        if wanted is not None and role_in(db, wanted, viewer) is not None:
            return True
    return (
        db.scalar(
            select(Course.id)
            .join(ClassRoleRow, ClassRoleRow.class_id == Course.class_id)
            .where(
                ClassRoleRow.user_id == viewer.id,
                Course.id.in_(enrolled_courses(student)),
            )
            .limit(1)
        )
        is not None
    )


def _is_class_rep(db: Session, user: User) -> bool:
    """The rep of their own class (not an assistant): their photo is trusted (ADR 0040)."""
    klass = class_of(db, user)
    return klass is not None and role_in(db, klass.id, user) is ClassRole.REP


def _trust(p: EnrolmentPhoto, user: User, now: datetime) -> None:
    p.status = PhotoStatus.APPROVED
    p.decided_by = user.id
    p.decided_at = now


@router.get("/me/photo")
def my_photo(user: Student, db: DB, clock: AppClock) -> PhotoStateOut:
    p = db.get(EnrolmentPhoto, user.id)
    if p is None:
        return PhotoStateOut(status="none")
    # A rep's photo sent before ADR 0040 is still waiting, with nobody able to approve it.
    if p.status is PhotoStatus.PENDING and p.data_enc is not None and _is_class_rep(db, user):
        _trust(p, user, clock.now())
        db.commit()
        log.info("enrolment photo trusted (class rep) user_id=%s", user.id)
    return PhotoStateOut(status=p.status.value, submitted_at=p.submitted_at)


@router.get("/me/photo/image")
def my_photo_image(user: Student, db: DB, box: AppSecretBox) -> Response:
    """The student's own photo, so they can see what their class rep sees."""
    p = db.get(EnrolmentPhoto, user.id)
    if p is None or p.data_enc is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no photo")
    return jpeg_response(box.open(p.data_enc, photo_aad(user.id)))


@router.put("/me/photo")
def submit_photo(
    body: PhotoIn,
    user: Student,
    db: DB,
    clock: AppClock,
    box: AppSecretBox,
    settings: AppSettings,
) -> PhotoStateOut:
    if is_demo(user):
        raise HTTPException(status.HTTP_409_CONFLICT, "The demo keeps no photos.")
    if user.consent_version != settings.consent_policy_version:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "agree to the current consent text first")
    try:
        jpeg = decode_jpeg(body.photo)
    except ValueError as exc:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, str(exc)) from None
    p = db.get(EnrolmentPhoto, user.id)
    # An approved photo cannot be swapped by whoever holds the phone.
    if p is not None and p.status is PhotoStatus.APPROVED:
        raise HTTPException(
            status.HTTP_409_CONFLICT, "your photo is already approved; delete it to change it"
        )
    if p is None:
        p = EnrolmentPhoto(user_id=user.id)
        db.add(p)
    p.data_enc = box.seal(jpeg, photo_aad(user.id))
    p.status = PhotoStatus.PENDING
    p.submitted_at = clock.now()
    p.decided_by = None
    p.decided_at = None
    if _is_class_rep(db, user):
        _trust(p, user, clock.now())
    db.commit()
    log.info("enrolment photo submitted user_id=%s status=%s", user.id, p.status.value)
    return PhotoStateOut(status=p.status.value, submitted_at=p.submitted_at)


@router.delete("/me/photo", status_code=status.HTTP_204_NO_CONTENT)
def delete_photo(user: Student, db: DB) -> None:
    p = db.get(EnrolmentPhoto, user.id)
    if p is not None:
        db.delete(p)
        db.commit()
        log.info("enrolment photo deleted user_id=%s", user.id)


@router.get("/photos/pending")
def pending_photos(user: CurrentUser, db: DB) -> list[PendingPhotoOut]:
    """Photos waiting in the classes I run, never my own."""
    rows = db.execute(
        select(EnrolmentPhoto, User)
        .join(User, User.id == EnrolmentPhoto.user_id)
        .join(
            SchoolClass,
            (SchoolClass.dept == User.dept) & (SchoolClass.entry_year == User.entry_year),
        )
        .join(ClassRoleRow, ClassRoleRow.class_id == SchoolClass.id)
        .where(
            ClassRoleRow.user_id == user.id,
            User.id != user.id,
            User.role == UserRole.STUDENT,
            EnrolmentPhoto.status == PhotoStatus.PENDING,
        )
        .order_by(EnrolmentPhoto.submitted_at)
    ).all()
    return [
        PendingPhotoOut(
            user_id=u.id,
            name=u.name,
            matric_no=u.matric_no,
            email=u.email,
            submitted_at=p.submitted_at,
        )
        for p, u in rows
    ]


@router.get("/photos/{user_id}")
def view_photo(user_id: uuid.UUID, user: CurrentUser, db: DB, box: AppSecretBox) -> Response:
    student = db.get(User, user_id)
    if student is None or not may_see_photo(db, user, student):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no photo")
    p = db.get(EnrolmentPhoto, user_id)
    if p is None or p.data_enc is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no photo")
    return jpeg_response(box.open(p.data_enc, photo_aad(user_id)))


@router.post("/photos/{user_id}")
def decide_photo(
    user_id: uuid.UUID, body: DecisionIn, user: CurrentUser, db: DB, clock: AppClock
) -> PhotoStateOut:
    student = db.get(User, user_id)
    klass = None if student is None else class_of(db, student)
    if klass is None or role_in(db, klass.id, user) is None:
        raise HTTPException(
            status.HTTP_403_FORBIDDEN, "only the student's class rep or an assistant can do this"
        )
    if user_id == user.id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "someone else has to approve your photo")
    p = db.get(EnrolmentPhoto, user_id)
    if p is None or p.data_enc is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no photo")
    p.status = PhotoStatus.APPROVED if body.approve else PhotoStatus.REJECTED
    if not body.approve:
        p.data_enc = None
    p.decided_by = user.id
    p.decided_at = clock.now()
    db.commit()
    log.info("enrolment photo %s user_id=%s by=%s", p.status.value, user_id, user.id)
    return PhotoStateOut(status=p.status.value, submitted_at=p.submitted_at)
