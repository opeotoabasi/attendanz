"""Check-in verification pipeline.

Order of checks (ADR 0004 says which outcomes reject and which go to review):

  1. Payload well-formed                     -> else REJECT  malformed
  2. Session found from short_id + window    -> else REJECT  unknown_session
  3. Student enrolled in the course          -> else REJECT  not_enrolled
  4. Device exists                           -> else REJECT  unknown_device
  5. Signature valid for that device's key   -> else REJECT  bad_signature
  6. Nonce never seen before                 -> else REJECT  replayed_nonce
  7. Not already checked in to this session  -> else REJECT  already_checked_in
  8. Within 24 h of the session closing      -> else REJECT  offline_too_late (ADR 0008)
  9. Each proof, device status, role, tier  -> problems become FLAGS (stored, sent to review)
 10. Score and status (ADR 0015)

The phone names the session by its 32-bit short id (from the advert or sound frame), not
its UUID, because an offline phone never learns the UUID. The short id is unique among live
sessions, so the short id plus the newest window a token was heard in identifies the
session (docs/token-spec.md section 6, ADR 0009).

Each room signal comes with its own proof (token-spec v3). A signal counts only if its
proof passes every check; a failed proof raises its flag.

Never logs tokens, nonces, signatures or secrets.
"""

import logging
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timedelta

from cryptography.exceptions import InvalidTag
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from attendanz.billing import may_check_in
from attendanz.checkins.schemas import CheckinIn
from attendanz.classes import enrolled_courses, role_in
from attendanz.config import Settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.crypto.signature import canonical_message, verify_signature
from attendanz.crypto.token import (
    WINDOW_TOLERANCE,
    is_fresh,
    token_matches,
    window_at,
    window_at_ms,
    window_in_session,
)
from attendanz.demo import is_demo
from attendanz.models import (
    Checkin,
    ClassSession,
    Course,
    Device,
    DeviceStatus,
    Lecture,
    Selfie,
    Tier,
    User,
    UserRole,
)
from attendanz.scoring import OPEN_IGNORES, Flag, ScoreInput, decide, tier_flags
from attendanz.selfies import gesture_for, selfie_aad, selfie_needed

log = logging.getLogger(__name__)


class Reject:
    MALFORMED = "malformed"
    UNKNOWN_SESSION = "unknown_session"
    NOT_ENROLLED = "not_enrolled"
    UNKNOWN_DEVICE = "unknown_device"
    BAD_SIGNATURE = "bad_signature"
    REPLAYED_NONCE = "replayed_nonce"
    ALREADY_CHECKED_IN = "already_checked_in"
    OFFLINE_TOO_LATE = "offline_too_late"
    # The free months are over and nothing is paid (ADR 0030): the rep can still mark them.
    NOT_PAID = "not_paid"


@dataclass
class Outcome:
    status: str  # "accepted" | "pending_review" | "rejected"
    reason: str | None = None
    checkin_id: uuid.UUID | None = None
    score: int | None = None
    offline: bool | None = None
    flags: list[str] = field(default_factory=list)
    session_id: uuid.UUID | None = None


@dataclass(frozen=True)
class RequestMeta:
    ip_address: str | None
    user_agent: str | None


def _reject(reason: str, user: User, session_id: uuid.UUID | None) -> Outcome:
    log.info("checkin rejected reason=%s user_id=%s session=%s", reason, user.id, session_id)
    return Outcome(status="rejected", reason=reason, session_id=session_id)


def _window_distance(window: int, session: ClassSession) -> int:
    """0 if `window` lies inside the session (with tolerance), else windows away from it."""
    first = window_at(session.started_at) - WINDOW_TOLERANCE
    last = window_at(session.closes_at()) + WINDOW_TOLERANCE
    return max(first - window, 0, window - last)


def find_session(db: Session, user: User, short_id: int, window: int) -> ClassSession | str:
    """The session a check-in is for, or a reject reason.

    Among the student's own courses, prefer the session whose lifetime contains the window,
    else the nearest one (the window check then flags it). Short ids are random 32-bit
    values unique among live sessions, so more than one candidate is very rare.
    """
    candidates = db.scalars(
        select(ClassSession).where(
            ClassSession.short_id == short_id,
            ClassSession.course_id.in_(enrolled_courses(user)),
        )
    ).all()
    if user.role is UserRole.STUDENT and candidates:
        return min(
            candidates,
            key=lambda s: (_window_distance(window, s), -s.started_at.timestamp()),
        )
    others = db.scalars(select(ClassSession).where(ClassSession.short_id == short_id)).all()
    if any(_window_distance(window, s) == 0 for s in others):
        return Reject.NOT_ENROLLED
    return Reject.UNKNOWN_SESSION


def process_checkin(
    db: Session,
    *,
    settings: Settings,
    box: SecretBox,
    user: User,
    item: CheckinIn,
    now: datetime,
    meta: RequestMeta,
) -> Outcome:
    """Verify one check-in and store it unless it is rejected. Caller commits."""
    newest = item.newest_window()
    found = find_session(db, user, item.short_id_int(), newest)
    if isinstance(found, str):
        return _reject(found, user, None)
    session = found
    # Judged at the session's start, so a check-in sent later from the phone's queue counts.
    if not may_check_in(db, user, session.started_at):
        return _reject(Reject.NOT_PAID, user, session.id)

    device = db.get(Device, item.device_id)
    if device is None:
        return _reject(Reject.UNKNOWN_DEVICE, user, session.id)

    fields = item.signed_fields()
    message = canonical_message(fields)
    keys = [device.public_key]
    if session.tier is Tier.OPEN and device.open_public_key is not None:
        keys.append(device.open_public_key)
    if not any(verify_signature(key, message, item.signature_bytes()) for key in keys):
        return _reject(Reject.BAD_SIGNATURE, user, session.id)

    nonce = item.nonce_bytes()
    if db.scalar(select(Checkin.id).where(Checkin.nonce == nonce)) is not None:
        return _reject(Reject.REPLAYED_NONCE, user, session.id)

    if (
        db.scalar(
            select(Checkin.id).where(Checkin.session_id == session.id, Checkin.user_id == user.id)
        )
        is not None
    ):
        return _reject(Reject.ALREADY_CHECKED_IN, user, session.id)

    flags: list[str] = []
    # A phone may have started a lecture the server had cancelled meanwhile (ADR 0018).
    if session.lecture_id is not None:
        cancelled = db.scalar(select(Lecture.cancelled_at).where(Lecture.id == session.lecture_id))
        if cancelled is not None:
            flags.append(Flag.LECTURE_CANCELLED)
    closes_at = session.closes_at()
    if now > closes_at + timedelta(hours=settings.offline_grace_hours):
        return _reject(Reject.OFFLINE_TOO_LATE, user, session.id)

    # --- Place and time --------------------------------------------------------------------
    fresh = is_fresh(newest, now)
    offline = item.queued and not fresh
    if offline:
        if newest > window_at(now) + WINDOW_TOLERANCE:
            flags.append(Flag.WINDOW_IN_FUTURE)
        # The phone's clock is the only evidence of when an offline check-in happened, so
        # its timestamp must at least agree with the windows it claims.
        if abs(window_at_ms(item.client_timestamp) - newest) > WINDOW_TOLERANCE:
            flags.append(Flag.CLIENT_TIME_MISMATCH)

    try:
        secret: bytes | None = box.open(session.secret_enc, session.id.bytes)
    except InvalidTag:
        # Server-side fault (wrong key): do not blame the student; review instead.
        log.error("session secret failed to decrypt session=%s", session.id)
        secret = None

    proven: list[str] = []
    for proof in fields.proofs:
        problems = []
        if not item.queued and not is_fresh(proof.window, now):
            problems.append(Flag.STALE_TOKEN)
        if not window_in_session(proof.window, session.started_at, closes_at):
            problems.append(Flag.WINDOW_OUTSIDE_SESSION)
        if secret is None or not token_matches(
            secret, session.id, proof.window, proof.token, proof.signal
        ):
            problems.append(Flag.TOKEN_MISMATCH)
        if problems:
            flags.extend(p for p in problems if p not in flags)
        else:
            proven.append(proof.signal)

    flags.extend(tier_flags(session.tier, proven))

    # --- Person and device -----------------------------------------------------------------
    if device.user_id != user.id:
        flags.append(Flag.DEVICE_NOT_BOUND_TO_USER)
    elif device.status is DeviceStatus.REVOKED:
        flags.append(Flag.DEVICE_REVOKED)
    elif device.status is DeviceStatus.PENDING_REVERIFICATION:
        flags.append(Flag.DEVICE_PENDING_REVERIFICATION)
    # What key attestation showed at binding (ADR 0010, 0011).
    ignored = OPEN_IGNORES if session.tier is Tier.OPEN else frozenset()
    flags.extend(f for f in device.trust_flags if f not in flags and f not in ignored)

    # A photo is kept only when one is needed, and only with consent to the current text.
    selfie = item.selfie_bytes()
    keep_selfie = False
    if not is_demo(user) and selfie_needed(session, user.id, device):
        keep_selfie = selfie is not None and user.consent_version == settings.consent_policy_version
        flags.append(Flag.SELFIE_TO_REVIEW if keep_selfie else Flag.SELFIE_MISSING)

    course = db.get(Course, session.course_id)
    if course is not None and role_in(db, course.class_id, user) is not None:
        flags.append(Flag.CLASS_REP_SELF_CHECKIN)  # rep or assistant: ADR 0003, 0013

    score, status = decide(ScoreInput(proven=proven, offline=offline, flags=flags))

    checkin = Checkin(
        id=uuid.uuid4(),
        session_id=session.id,
        user_id=user.id,
        device_id=device.id,
        window=newest,
        client_timestamp_ms=item.client_timestamp,
        received_at=now,
        signals=sorted(fields.signals),
        proven_signals=proven,
        gps=item.gps,
        nonce=nonce,
        offline=offline,
        flags=flags,
        score=score,
        status=status,
        ip_address=meta.ip_address,
        user_agent=(meta.user_agent or "")[:512] or None,
    )
    try:
        with db.begin_nested():
            db.add(checkin)
            db.flush()
            if keep_selfie and selfie is not None:
                db.add(
                    Selfie(
                        checkin_id=checkin.id,
                        data_enc=box.seal(selfie, selfie_aad(checkin.id)),
                        gesture=gesture_for(session.short_id, user.id),
                        created_at=now,
                    )
                )
    except IntegrityError as exc:
        # Lost a race with a concurrent request carrying the same nonce or student.
        constraint = getattr(getattr(exc.orig, "diag", None), "constraint_name", "") or ""
        reason = Reject.REPLAYED_NONCE if "nonce" in constraint else Reject.ALREADY_CHECKED_IN
        return _reject(reason, user, session.id)

    log.info(
        "checkin stored status=%s score=%d offline=%s flags=%s user_id=%s session=%s",
        status.value,
        score,
        offline,
        ",".join(flags) or "-",
        user.id,
        session.id,
    )
    return Outcome(
        status=status.value,
        checkin_id=checkin.id,
        score=score,
        offline=offline,
        flags=flags,
        session_id=session.id,
    )
