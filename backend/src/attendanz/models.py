"""Database tables (CLAUDE.md "Core data model", plus auth and enrolment tables)."""

import enum
import uuid
from datetime import datetime

from sqlalchemy import (
    BigInteger,
    Boolean,
    DateTime,
    Enum,
    ForeignKey,
    Index,
    Integer,
    LargeBinary,
    String,
    Text,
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


class MemberRole(enum.StrEnum):
    STUDENT = "student"
    CLASS_REP = "class_rep"
    LECTURER = "lecturer"


class Tier(enum.StrEnum):
    LECTURE = "lecture"
    TUTORIAL = "tutorial"
    TEST = "test"


class CheckinStatus(enum.StrEnum):
    ACCEPTED = "accepted"
    PENDING_REVIEW = "pending_review"


class Verdict(enum.StrEnum):
    MATCH = "match"
    NO_MATCH = "no_match"
    UNSURE = "unsure"


class User(Base):
    __tablename__ = "users"

    id: Mapped[uuid.UUID] = _pk()
    email: Mapped[str] = mapped_column(String(320), unique=True)
    matric_no: Mapped[str | None] = mapped_column(String(64), unique=True)
    name: Mapped[str | None] = mapped_column(String(200))
    role: Mapped[UserRole] = mapped_column(_enum(UserRole, "user_role"))
    consent_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    consent_version: Mapped[str | None] = mapped_column(String(64))
    created_at: Mapped[datetime] = _created()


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
    # Android key attestation certificate chain (base64 DER list), as sent at binding.
    attestation: Mapped[list[str] | None] = mapped_column(JSONB)
    # What the attestation showed (ADR 0011): flags copied onto every check-in from this
    # device, and where the key lives ("software", "tee", "strongbox"; null if unknown).
    trust_flags: Mapped[list[str]] = mapped_column(JSONB, server_default=text("'[]'::jsonb"))
    security_level: Mapped[str | None] = mapped_column(String(16))
    status: Mapped[DeviceStatus] = mapped_column(_enum(DeviceStatus, "device_status"))
    created_at: Mapped[datetime] = _created()
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class Course(Base):
    __tablename__ = "courses"

    id: Mapped[uuid.UUID] = _pk()
    code: Mapped[str] = mapped_column(String(32))
    title: Mapped[str] = mapped_column(String(200))
    created_by: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    created_at: Mapped[datetime] = _created()


class CourseMember(Base):
    __tablename__ = "course_members"

    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), primary_key=True
    )
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    role: Mapped[MemberRole] = mapped_column(_enum(MemberRole, "member_role"))
    # False only for a class rep the lecturer has not yet confirmed (ADR 0003).
    confirmed: Mapped[bool] = mapped_column(Boolean, default=True)
    added_at: Mapped[datetime] = _created()


class CourseInvite(Base):
    __tablename__ = "course_invites"
    __table_args__ = (UniqueConstraint("course_id", "email"),)

    id: Mapped[uuid.UUID] = _pk()
    course_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("courses.id", ondelete="CASCADE"))
    email: Mapped[str] = mapped_column(String(320), index=True)
    invited_by: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    created_at: Mapped[datetime] = _created()
    accepted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class ClassSession(Base):
    """One attendance session (a single meeting of a course)."""

    __tablename__ = "sessions"

    id: Mapped[uuid.UUID] = _pk()
    course_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("courses.id", ondelete="CASCADE"), index=True
    )
    started_by: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"))
    tier: Mapped[Tier] = mapped_column(_enum(Tier, "session_tier"))
    relay_enabled: Mapped[bool] = mapped_column(Boolean, default=False)
    # Unconfirmed if started by a class rep the lecturer has not confirmed (ADR 0003).
    confirmed: Mapped[bool] = mapped_column(Boolean)
    # 32-bit id carried in the Bluetooth advert (token-spec section 3).
    short_id: Mapped[int] = mapped_column(BigInteger, index=True)
    secret_enc: Mapped[bytes] = mapped_column(LargeBinary)
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    ended_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))

    def closes_at(self) -> datetime:
        return self.ended_at or self.expires_at

    def is_live(self, now: datetime) -> bool:
        return self.ended_at is None and now < self.expires_at


class Checkin(Base):
    __tablename__ = "checkins"
    __table_args__ = (UniqueConstraint("session_id", "user_id"),)

    id: Mapped[uuid.UUID] = _pk()
    session_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("sessions.id", ondelete="CASCADE"))
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("users.id"), index=True)
    device_id: Mapped[uuid.UUID] = mapped_column(ForeignKey("devices.id"))
    window: Mapped[int] = mapped_column(BigInteger)
    client_timestamp_ms: Mapped[int] = mapped_column(BigInteger)
    received_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)
    signals: Mapped[list[str]] = mapped_column(JSONB)
    gps: Mapped[str | None] = mapped_column(String(64))
    nonce: Mapped[bytes] = mapped_column(LargeBinary, unique=True)
    offline: Mapped[bool] = mapped_column(Boolean)
    flags: Mapped[list[str]] = mapped_column(JSONB)
    score: Mapped[int] = mapped_column(Integer)
    status: Mapped[CheckinStatus] = mapped_column(_enum(CheckinStatus, "checkin_status"))
    # Personal data, deleted after 90 days (ADR 0007).
    ip_address: Mapped[str | None] = mapped_column(INET)
    user_agent: Mapped[str | None] = mapped_column(Text)


class Review(Base):
    """Human review of a doubtful check-in. Filled in Phase 4."""

    __tablename__ = "reviews"

    id: Mapped[uuid.UUID] = _pk()
    checkin_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("checkins.id", ondelete="CASCADE"), index=True
    )
    reviewer_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id"))
    verdict: Mapped[Verdict | None] = mapped_column(_enum(Verdict, "review_verdict"))
    created_at: Mapped[datetime] = _created()
    decided_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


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
