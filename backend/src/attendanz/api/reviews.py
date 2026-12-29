"""The review queue (ADR 0020): the class rep and assistant reps decide the check-ins a
machine would not accept on its own. Nobody reviews their own (ADR 0003)."""

import logging
import uuid
from datetime import datetime

from fastapi import APIRouter, HTTPException, Response, status
from pydantic import BaseModel
from sqlalchemy import exists, select

from attendanz.api.photos import jpeg_response
from attendanz.classes import require_course_runner
from attendanz.deps import DB, AppClock, AppSecretBox, AppSettings, CurrentUser
from attendanz.metrics import Event, count_event
from attendanz.models import (
    Checkin,
    CheckinStatus,
    ClassRoleRow,
    ClassSession,
    Course,
    Device,
    DeviceStatus,
    EnrolmentPhoto,
    PhotoStatus,
    Review,
    Selfie,
    Tier,
    User,
    Verdict,
)
from attendanz.retention import purge_selfies
from attendanz.selfies import selfie_aad

log = logging.getLogger(__name__)
router = APIRouter(prefix="/reviews", tags=["reviews"])

QUEUE_LIMIT = 200


class ReviewItemOut(BaseModel):
    checkin_id: uuid.UUID
    course_code: str
    course_title: str
    session_started_at: datetime
    tier: Tier
    user_id: uuid.UUID
    name: str | None
    matric_no: str | None
    email: str
    received_at: datetime
    offline: bool
    flags: list[str]
    proven_signals: list[str]
    gesture: str | None  # set when there is a selfie to look at
    has_enrolment_photo: bool  # an approved one, to compare with
    unsure_count: int


class VerdictIn(BaseModel):
    verdict: Verdict


class VerdictOut(BaseModel):
    status: CheckinStatus
    device_reverified: bool


@router.get("")
def review_queue(
    user: CurrentUser, db: DB, clock: AppClock, settings: AppSettings
) -> list[ReviewItemOut]:
    """What is waiting for me, oldest first. Leaves out my own check-ins and those I have
    already marked unsure: they need someone else."""
    purge_selfies(db, clock.now(), settings.selfie_days)
    mine = exists().where(Review.checkin_id == Checkin.id, Review.reviewer_id == user.id)
    rows = db.execute(
        select(Checkin, User, ClassSession, Course, Selfie.gesture, EnrolmentPhoto.status)
        .join(User, User.id == Checkin.user_id)
        .join(ClassSession, ClassSession.id == Checkin.session_id)
        .join(Course, Course.id == ClassSession.course_id)
        .join(ClassRoleRow, ClassRoleRow.class_id == Course.class_id)
        .outerjoin(Selfie, Selfie.checkin_id == Checkin.id)
        .outerjoin(EnrolmentPhoto, EnrolmentPhoto.user_id == Checkin.user_id)
        .where(
            ClassRoleRow.user_id == user.id,
            Checkin.user_id != user.id,
            Checkin.status == CheckinStatus.PENDING_REVIEW,
            ~mine,
        )
        .order_by(Checkin.received_at)
        .limit(QUEUE_LIMIT)
    ).all()
    ids = [r[0].id for r in rows]
    unsure: dict[uuid.UUID, int] = {}
    for checkin_id in db.scalars(
        select(Review.checkin_id).where(
            Review.checkin_id.in_(ids), Review.verdict == Verdict.UNSURE
        )
    ):
        unsure[checkin_id] = unsure.get(checkin_id, 0) + 1
    return [
        ReviewItemOut(
            checkin_id=c.id,
            course_code=course.code,
            course_title=course.title,
            session_started_at=s.started_at,
            tier=s.tier,
            user_id=u.id,
            name=u.name,
            matric_no=u.matric_no,
            email=u.email,
            received_at=c.received_at,
            offline=c.offline,
            flags=c.flags,
            proven_signals=c.proven_signals,
            gesture=gesture,
            has_enrolment_photo=photo is PhotoStatus.APPROVED,
            unsure_count=unsure.get(c.id, 0),
        )
        for c, u, s, course, gesture, photo in rows
    ]


def _reviewable(db: DB, checkin_id: uuid.UUID, user: User) -> Checkin:
    checkin = db.get(Checkin, checkin_id)
    if checkin is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "check-in not found")
    session = db.get(ClassSession, checkin.session_id)
    assert session is not None  # noqa: S101 (foreign key)
    require_course_runner(db, session.course_id, user)
    if checkin.user_id == user.id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "you cannot review your own check-in")
    return checkin


@router.get("/{checkin_id}/selfie")
def view_selfie(checkin_id: uuid.UUID, user: CurrentUser, db: DB, box: AppSecretBox) -> Response:
    _reviewable(db, checkin_id, user)
    selfie = db.get(Selfie, checkin_id)
    if selfie is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "no selfie")
    return jpeg_response(box.open(selfie.data_enc, selfie_aad(checkin_id)))


@router.post("/{checkin_id}")
def decide(
    checkin_id: uuid.UUID, body: VerdictIn, user: CurrentUser, db: DB, clock: AppClock
) -> VerdictOut:
    """Match accepts, no match refuses, unsure leaves it for someone else. A decision made
    by a person can be corrected; one accepted by the machine is not up for review."""
    checkin = _reviewable(db, checkin_id, user)
    reviews = db.scalars(select(Review).where(Review.checkin_id == checkin_id)).all()
    if checkin.status is not CheckinStatus.PENDING_REVIEW and not reviews:
        raise HTTPException(status.HTTP_409_CONFLICT, "this check-in is not waiting for review")

    now = clock.now()
    row = next((r for r in reviews if r.reviewer_id == user.id), None)
    if row is None:
        row = Review(checkin_id=checkin_id, reviewer_id=user.id)
        db.add(row)
    row.verdict = body.verdict
    row.decided_at = now

    checkin.status = {
        Verdict.MATCH: CheckinStatus.ACCEPTED,
        Verdict.NO_MATCH: CheckinStatus.REJECTED,
        Verdict.UNSURE: CheckinStatus.PENDING_REVIEW,
    }[body.verdict]

    reverified = False
    selfie = db.get(Selfie, checkin_id)
    if selfie is not None and body.verdict is not Verdict.UNSURE:
        device = None if checkin.device_id is None else db.get(Device, checkin.device_id)
        # The reviewer saw the student's face with this new phone: trust the phone.
        if (
            body.verdict is Verdict.MATCH
            and device is not None
            and device.user_id == checkin.user_id
            and device.status is DeviceStatus.PENDING_REVERIFICATION
        ):
            device.status = DeviceStatus.ACTIVE
            reverified = True
        db.delete(selfie)  # decided: the photo has done its job
        count_event(db, Event.SELFIE_DELETED_REVIEWED, now=now)
    db.commit()
    log.info(
        "review checkin=%s verdict=%s by=%s reverified=%s",
        checkin_id,
        body.verdict.value,
        user.id,
        reverified,
    )
    return VerdictOut(status=checkin.status, device_reverified=reverified)
