"""Database tables (CLAUDE.md "Core data model", plus auth and enrolment tables)."""

import enum
import uuid
from datetime import date, datetime, time

from sqlalchemy import (
    BigInteger,
    Boolean,
    Date,
    DateTime,
    Enum,
    ForeignKey,
    Index,
    Integer,
    LargeBinary,
    String,
    Text,
    Time,
    UniqueConstraint,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import INET, JSONB
from sqlalchemy.orm import Mapped, mapped_column

from attendanz.db import Base


def _enum(cls: type[enum.Enum], name: str) -> Enum:
    # Store the lowercase value, not the Python member name.
    return Enum(cls, name=name, values_callable=lambda e: [m.value for m in e])


def _pk() -> Mapped[uuid.UUID]:
    return mapped_column(primary_key=True, default=uuid.uuid4)


def _created() -> Mapped[datetime]:
    return mapped_column(DateTime(timezone=True), server_default=func.now())


class UserRole(enum.StrEnum):
    STUDENT = "student"
    STAFF = "staff"
    ADMIN = "admin"


class DeviceStatus(enum.StrEnum):
    ACTIVE = "active"
    PENDING_REVERIFICATION = "pending_reverification"
    REVOKED = "revoked"


class ClassRole(enum.StrEnum):
    """Who runs a class (ADR 0013). Ordinary members have no row: membership comes from the
    department and entry year in their school email."""

    REP = "rep"
    ASSISTANT = "assistant"


class CourseStudentKind(enum.StrEnum):
    EXTRA = "extra"  # a student from another class (e.g. a carry-over)
    EXCLUDED = "excluded"  # a class member who does not take this course (e.g. an elective)


class Tier(enum.StrEnum):
    OPEN = "open"  # being there is enough: no fingerprint, no selfie (ADR 0024)
    LECTURE = "lecture"
    TUTORIAL = "tutorial"
    TEST = "test"


class CheckinStatus(enum.StrEnum):
    ACCEPTED = "accepted"
    PENDING_REVIEW = "pending_review"
    REJECTED = "rejected"  # only ever by a person, in review (never by a score)


class Verdict(enum.StrEnum):
    MATCH = "match"
    NO_MATCH = "no_match"
    UNSURE = "unsure"


class PhotoStatus(enum.StrEnum):
    PENDING = "pending"  # waiting for the class rep or an assistant
    APPROVED = "approved"
    REJECTED = "rejected"  # the picture is deleted; the student takes another


class User(Base):
    __tablename__ = "users"

    id: Mapped[uuid.UUID] = _pk()
    email: Mapped[str] = mapped_column(String(320), unique=True)
    matric_no: Mapped[str | None] = mapped_column(String(64), unique=True)
    name: Mapped[str | None] = mapped_column(String(200))
    # From the school email (ADR 0002): which class the student belongs to (ADR 0013).
    dept: Mapped[str | None] = mapped_column(String(8))
    entry_year: Mapped[int | None] = mapped_column(Integer)
    role: Mapped[UserRole] = mapped_column(_enum(UserRole, "user_role"))
    consent_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    consent_version: Mapped[str | None] = mapped_column(String(64))
    created_at: Mapped[datetime] = _created()
    # Free use ends here unless paid for (ADR 0030): three months from sign-up, and for those
    # who had an account before payments existed, three months from that day.
    trial_ends_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=text("now() + interval '90 days'")
    )


class Device(Base):
    __tablename__ = "devices"
    __table_args__ = (
        # One device per student that is not revoked (active or pending re-verification).
        Index(
            "uq_devices_one_live_per_user",
            "user_id",
            unique=True,
            postgresql_where=text("status <> 'revoked'"),
        ),
    )

    id: Mapped[uuid.UUID] = _pk()
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    public_key: Mapped[bytes] = mapped_column(LargeBinary)  # SPKI DER
    key_alg: Mapped[str] = mapped_column(String(32), default="EC_P256")
    # A second key on the same phone that needs no fingerprint, accepted for Open sessions
    # only (ADR 0024).
    open_public_key: Mapped[bytes | None] = mapped_column(LargeBinary)
    # Android key attestation certificate chain (base64 DER list), as sent at binding.
    attestation: Mapped[list[str] | None] = mapped_column(JSONB)
    # What the attestation showed (ADR 0011): flags copied onto every check-in from this
    # device, and where the key lives ("software", "tee", "strongbox"; null if unknown).
    trust_flags: Mapped[list[str]] = mapped_column(JSONB, server_default=text("'[]'::jsonb"))
    security_level: Mapped[str | None] = mapped_column(String(16))
    status: Mapped[DeviceStatus] = mapped_column(_enum(DeviceStatus, "device_status"))
    created_at: Mapped[datetime] = _created()
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class SchoolClass(Base):
    """A set of students: one department and entry year, e.g. EEG 2025 (ADR 0013)."""

    __tablename__ = "classes"
    __table_args__ = (UniqueConstraint("dept", "entry_year"),)

    id: Mapped[uuid.UUID] = _pk()
    dept: Mapped[str] = mapped_column(String(8))
    entry_year: Mapped[int] = mapped_column(Integer)
    name: Mapped[str] = mapped_column(String(100))
    # The department's full name for printed registers, e.g. "Electronic and Electrical
    # Engineering"; the rep types it once. Only the code ("EEG") is known from emails.
    department_name: Mapped[str | None] = mapped_column(String(150))
    # Lectures are generated from the timetable between these dates (ADR 0014).
    semester_start: Mapped[date | None] = mapped_column(Date)
    semester_end: Mapped[date | None] = mapped_column(Date)
    created_at: Mapped[datetime] = _created()


class ClassRoleRow(Base):
    __tablename__ = "class_roles"
    __table_args__ = (
        # One rep per class; any number of assistants.
        Index(
            "uq_class_roles_one_rep",
            "class_id",
            unique=True,
            postgresql_where=text("role = 'rep'"),
        ),
    )

    class_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("classes.id", ondelete="CASCADE"), primary_key=True
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    role: Mapped[ClassRole] = mapped_column(_enum(ClassRole, "class_role"))
    added_at: Mapped[datetime] = _created()


class RepCode(Base):
    """A one-time code that makes a student the rep of their class (ADR 0013). Only an HMAC
    of the code is stored."""

    __tablename__ = "rep_codes"

    id: Mapped[uuid.UUID] = _pk()
    dept: Mapped[str] = mapped_column(String(8))
    entry_year: Mapped[int] = mapped_column(Integer)
    code_hash: Mapped[bytes] = mapped_column(LargeBinary, unique=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    used_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    used_by: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id", ondelete="SET NULL"))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class RepCodeAttempt(Base):
    """Failed code entries, to limit guessing."""

    __tablename__ = "rep_code_attempts"

    id: Mapped[uuid.UUID] = _pk()
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class AdminAttempt(Base):
    """Wrong admin passwords, to limit guessing (ADR 0035). Cleared on a correct one."""

    __tablename__ = "admin_attempts"

    id: Mapped[uuid.UUID] = _pk()
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class JoinRequest(Base):
    """Someone who says they hold a matric number the school email does not prove: a student
    with no school email, or a second account for a number already taken. The class rep or an
    assistant decides (ADR 0027)."""

    __tablename__ = "join_requests"

    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    matric_no: Mapped[str] = mapped_column(String(64), index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class Course(Base):
    __tablename__ = "courses"
    __table_args__ = (UniqueConstraint("class_id", "code"),)

    id: Mapped[uuid.UUID] = _pk()
    class_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("classes.id", ondelete="CASCADE"), index=True
    )
    code: Mapped[str] = mapped_column(String(32))
    title: Mapped[str] = mapped_column(String(200))
    created_by: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    created_at: Mapped[datetime] = _created()


class CourseStudent(Base):
    """Changes to a course's default list (every member of its class)."""

    __tablename__ = "course_students"

    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), primary_key=True
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    kind: Mapped[CourseStudentKind] = mapped_column(_enum(CourseStudentKind, "course_student_kind"))
    added_at: Mapped[datetime] = _created()


class TimetableSlot(Base):
    """A weekly lecture time of a course (ADR 0014). Times are Nigerian time (WAT)."""

    __tablename__ = "timetable_slots"

    id: Mapped[uuid.UUID] = _pk()
    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), index=True
    )
    weekday: Mapped[int] = mapped_column(Integer)  # ISO: 1 Monday ... 7 Sunday
    start_time: Mapped[time] = mapped_column(Time)
    end_time: Mapped[time] = mapped_column(Time)
    venue: Mapped[str | None] = mapped_column(String(100))


class Lecture(Base):
    """One planned lecture: generated from a slot, or an extra one added by the rep."""

    __tablename__ = "lectures"
    __table_args__ = (UniqueConstraint("slot_id", "date"),)

    id: Mapped[uuid.UUID] = _pk()
    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), index=True
    )
    # Null for an extra lecture, or once its slot was deleted (kept: it had a session).
    slot_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("timetable_slots.id", ondelete="SET NULL")
    )
    extra: Mapped[bool] = mapped_column(Boolean, default=False)
    date: Mapped[date] = mapped_column(Date, index=True)
    starts_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    ends_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    venue: Mapped[str | None] = mapped_column(String(100))
    cancelled_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class ClassSession(Base):
    """One attendance session (a single meeting of a course)."""

    __tablename__ = "sessions"

    id: Mapped[uuid.UUID] = _pk()
    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), index=True
    )
    started_by: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    tier: Mapped[Tier] = mapped_column(_enum(Tier, "session_tier"))
    # The planned lecture it is for; null for an unscheduled session (ADR 0014).
    lecture_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("lectures.id", ondelete="SET NULL"), index=True
    )
    relay_enabled: Mapped[bool] = mapped_column(Boolean, default=False)
    # Made ahead for a planned lecture and not yet started by anyone (ADR 0018). Until then
    # started_at is the earliest start the lecture allows and expires_at the lecture's end.
    prepared: Mapped[bool] = mapped_column(Boolean, default=False, server_default=text("false"))
    # A class taken on paper before Attendanz, entered afterwards by a rep (ADR 0037). Born
    # ended: nobody can check in to it.
    on_paper: Mapped[bool] = mapped_column(Boolean, default=False, server_default=text("false"))
    # 32-bit id carried in the Bluetooth advert (token-spec section 3).
    short_id: Mapped[int] = mapped_column(BigInteger, index=True)
    secret_enc: Mapped[bytes] = mapped_column(LargeBinary)
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    ended_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))

    def closes_at(self) -> datetime:
        return self.ended_at or self.expires_at

    def is_live(self, now: datetime) -> bool:
        """Started by someone and not over: what reps resume and end."""
        return not self.prepared and self.is_open(now)

    def is_open(self, now: datetime) -> bool:
        """Students can check in: started (or prepared, inside its window) and not over."""
        return self.ended_at is None and self.started_at <= now < self.expires_at


class Checkin(Base):
    __tablename__ = "checkins"
    __table_args__ = (UniqueConstraint("session_id", "user_id"),)

    id: Mapped[uuid.UUID] = _pk()
    session_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("sessions.id", ondelete="CASCADE"))
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    # None only for whoever started the session, who is present without a phone (ADR 0023).
    device_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("devices.id"))
    window: Mapped[int] = mapped_column(BigInteger)
    client_timestamp_ms: Mapped[int] = mapped_column(BigInteger)
    received_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)
    signals: Mapped[list[str]] = mapped_column(JSONB)  # as the phone claimed them
    # Room signals whose proofs passed every check (token-spec v3); only these count.
    proven_signals: Mapped[list[str]] = mapped_column(JSONB)
    gps: Mapped[str | None] = mapped_column(String(64))
    nonce: Mapped[bytes] = mapped_column(LargeBinary, unique=True)
    offline: Mapped[bool] = mapped_column(Boolean)
    flags: Mapped[list[str]] = mapped_column(JSONB)
    score: Mapped[int] = mapped_column(Integer)
    status: Mapped[CheckinStatus] = mapped_column(_enum(CheckinStatus, "checkin_status"))
    # Set when a rep or assistant marked the student present themselves (ADR 0025).
    marked_by_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL")
    )
    mark_reason: Mapped[str | None] = mapped_column(String(32))
    mark_note: Mapped[str | None] = mapped_column(String(100))
    # Personal data, deleted after 90 days (ADR 0007).
    ip_address: Mapped[str | None] = mapped_column(INET)
    user_agent: Mapped[str | None] = mapped_column(Text)


class Review(Base):
    """One reviewer's decision on a doubtful check-in (ADR 0020)."""

    __tablename__ = "reviews"
    __table_args__ = (UniqueConstraint("checkin_id", "reviewer_id"),)

    id: Mapped[uuid.UUID] = _pk()
    checkin_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("checkins.id", ondelete="CASCADE"), index=True
    )
    reviewer_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id"))
    verdict: Mapped[Verdict | None] = mapped_column(_enum(Verdict, "review_verdict"))
    created_at: Mapped[datetime] = _created()
    decided_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class Selfie(Base):
    """The photo taken at a check-in. Deleted once a person has decided, or after
    `selfie_days` (docs/data-inventory.md)."""

    __tablename__ = "selfies"

    checkin_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("checkins.id", ondelete="CASCADE"), primary_key=True
    )
    data_enc: Mapped[bytes] = mapped_column(LargeBinary)
    gesture: Mapped[str] = mapped_column(String(32))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)


class EnrolmentPhoto(Base):
    """The face a student's selfies are compared with, by eye (ADR 0020)."""

    __tablename__ = "enrolment_photos"

    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    data_enc: Mapped[bytes | None] = mapped_column(LargeBinary)  # null once rejected
    status: Mapped[PhotoStatus] = mapped_column(_enum(PhotoStatus, "photo_status"))
    submitted_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    decided_by: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL")
    )
    decided_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class PushToken(Base):
    """Where to tell a student that their class is open (ADR 0022). Only if they asked."""

    __tablename__ = "push_tokens"

    token: Mapped[str] = mapped_column(Text, primary_key=True)
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class OtpCode(Base):
    __tablename__ = "otp_codes"

    id: Mapped[uuid.UUID] = _pk()
    email: Mapped[str] = mapped_column(String(320), index=True)
    code_hash: Mapped[bytes] = mapped_column(LargeBinary)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    attempts: Mapped[int] = mapped_column(Integer, default=0)
    used_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"

    id: Mapped[uuid.UUID] = _pk()
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    token_hash: Mapped[bytes] = mapped_column(LargeBinary, unique=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    # Set when this token was swapped for a new one (not when revoked for theft): allows a
    # short grace period if the phone never received the new one (ADR 0002 update).
    replaced_by_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("refresh_tokens.id", ondelete="SET NULL")
    )


class Payment(Base):
    """One attempt to pay for a plan through Novac (ADR 0030). Its period is set once, when
    Novac confirms it; a reversed payment keeps its period on record but no longer counts."""

    __tablename__ = "payments"

    id: Mapped[uuid.UUID] = _pk()
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    reference: Mapped[str] = mapped_column(String(64), unique=True)
    plan: Mapped[str] = mapped_column(String(16))
    amount: Mapped[int] = mapped_column(Integer)  # naira
    # pending | verification_pending | successful | failed | abandoned | reversed | mismatch
    status: Mapped[str] = mapped_column(String(24))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    verified_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    period_start: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    period_end: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class DailyCounter(Base):
    """How often something happened on a day (UTC): a number and never a person, so it holds
    no personal data (docs/data-inventory.md). Names are in `attendanz.metrics.Event`."""

    __tablename__ = "daily_counters"

    day: Mapped[date] = mapped_column(Date, primary_key=True)
    name: Mapped[str] = mapped_column(String(64), primary_key=True)
    count: Mapped[int] = mapped_column(BigInteger, default=0)


class RequestStat(Base):
    """How long the server took to answer, per minute, route and kind of answer. Only the
    route's pattern ("/sessions/{session_id}"), never the real address, a user or an IP."""

    __tablename__ = "request_stats"

    minute: Mapped[datetime] = mapped_column(DateTime(timezone=True), primary_key=True)
    route: Mapped[str] = mapped_column(String(120), primary_key=True)
    status_class: Mapped[str] = mapped_column(String(3), primary_key=True)  # "2xx", "4xx", ...
    count: Mapped[int] = mapped_column(Integer)
    total_ms: Mapped[int] = mapped_column(BigInteger)
    max_ms: Mapped[int] = mapped_column(Integer)
    # How many answers took at most 50, 100, 250, 500 and 1000 ms, and how many longer.
    le_50: Mapped[int] = mapped_column(Integer, default=0)
    le_100: Mapped[int] = mapped_column(Integer, default=0)
    le_250: Mapped[int] = mapped_column(Integer, default=0)
    le_500: Mapped[int] = mapped_column(Integer, default=0)
    le_1000: Mapped[int] = mapped_column(Integer, default=0)
    over_1000: Mapped[int] = mapped_column(Integer, default=0)
