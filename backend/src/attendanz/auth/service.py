"""Sign-in with a one-time code sent to the school email (ADR 0002)."""

import hashlib
import hmac
import logging
import secrets
from dataclasses import dataclass
from datetime import datetime, timedelta

from sqlalchemy import func, select, update
from sqlalchemy.orm import Session

from attendanz.auth.tokens import hash_refresh_token, issue_access_token, new_refresh_token
from attendanz.config import Settings
from attendanz.identity import Identity, classify_email
from attendanz.mailer import Mailer
from attendanz.models import OtpCode, RefreshToken, User, UserRole

log = logging.getLogger(__name__)

CODE_DIGITS = 6


class AuthError(Exception):
    """Sign-in failed. The message is safe to show to the user."""


class RateLimited(AuthError):
    pass


class ConsentRequired(AuthError):
    pass


@dataclass(frozen=True)
class TokenPair:
    access_token: str
    refresh_token: str
    expires_in: int


def _hash_code(settings: Settings, email: str, code: str) -> bytes:
    key = settings.jwt_secret.get_secret_value().encode("utf-8")
    return hmac.new(key, f"otp|{email}|{code}".encode(), hashlib.sha256).digest()


def request_code(
    db: Session, settings: Settings, mailer: Mailer, now: datetime, email: str
) -> None:
    identity = classify_email(email, settings)  # raises UnrecognisedEmail
    recent = db.scalar(
        select(func.count())
        .select_from(OtpCode)
        .where(OtpCode.email == identity.email, OtpCode.created_at > now - timedelta(minutes=15))
    )
    if (recent or 0) >= settings.otp_max_per_15_minutes:
        raise RateLimited("too many codes requested; try again later")

    # A new code replaces any earlier unused one.
    db.execute(
        update(OtpCode)
        .where(OtpCode.email == identity.email, OtpCode.used_at.is_(None))
        .values(used_at=now)
    )
    code = f"{secrets.randbelow(10**CODE_DIGITS):0{CODE_DIGITS}d}"
    db.add(
        OtpCode(
            email=identity.email,
            code_hash=_hash_code(settings, identity.email, code),
            created_at=now,
            expires_at=now + timedelta(minutes=settings.otp_minutes),
        )
    )
    db.commit()
    mailer.send_code(identity.email, code)


def verify_code(
    db: Session,
    settings: Settings,
    now: datetime,
    email: str,
    code: str,
    consent: bool,
) -> User:
    identity = classify_email(email, settings)
    otp = db.scalar(
        select(OtpCode)
        .where(
            OtpCode.email == identity.email,
            OtpCode.used_at.is_(None),
            OtpCode.expires_at > now,
        )
        .order_by(OtpCode.created_at.desc())
        .limit(1)
        .with_for_update()
    )
    if otp is None or otp.attempts >= settings.otp_max_attempts:
        raise AuthError("code is invalid or expired")

    if not hmac.compare_digest(otp.code_hash, _hash_code(settings, identity.email, code)):
        otp.attempts += 1
        db.commit()
        raise AuthError("code is invalid or expired")

    user = db.scalar(select(User).where(User.email == identity.email).with_for_update())
    if user is None or user.consent_at is None:
        if not consent:
            # Do not burn the code: the app asks for consent and retries.
            db.rollback()
            raise ConsentRequired("consent is required to create an account")
        user = _register(db, settings, now, identity, user)

    otp.used_at = now
    db.commit()
    log.info("user signed in user_id=%s role=%s", user.id, user.role.value)
    return user


def _register(
    db: Session, settings: Settings, now: datetime, identity: Identity, user: User | None
) -> User:
    """Create the account, or complete one made earlier by an enrolment list."""
    if user is None:
        user = User(
            email=identity.email,
            matric_no=identity.matric_no,
            name=identity.name_hint,
            dept=identity.dept,
            entry_year=identity.entry_year,
            role=UserRole.STUDENT if identity.kind == "student" else UserRole.STAFF,
        )
        db.add(user)
    if not user.name:
        user.name = identity.name_hint
    if user.dept is None and identity.dept is not None:
        user.dept, user.entry_year = identity.dept, identity.entry_year
    user.consent_at = now
    user.consent_version = settings.consent_policy_version
    db.flush()
    return user


def issue_tokens(
    db: Session,
    settings: Settings,
    now: datetime,
    user: User,
    *,
    replaces: RefreshToken | None = None,
) -> TokenPair:
    token, token_hash = new_refresh_token()
    new = RefreshToken(
        user_id=user.id,
        token_hash=token_hash,
        created_at=now,
        expires_at=now + timedelta(days=settings.refresh_token_days),
    )
    db.add(new)
    db.flush()
    if replaces is not None:
        replaces.revoked_at = now
        replaces.replaced_by_id = new.id
    db.commit()
    return TokenPair(
        access_token=issue_access_token(user, settings, now),
        refresh_token=token,
        expires_in=settings.access_token_minutes * 60,
    )


def rotate_refresh_token(
    db: Session, settings: Settings, now: datetime, refresh_token: str
) -> TokenPair:
    row = db.scalar(
        select(RefreshToken)
        .where(RefreshToken.token_hash == hash_refresh_token(refresh_token))
        .with_for_update()
    )
    if row is None or row.expires_at <= now:
        raise AuthError("refresh token is invalid or expired")
    if row.revoked_at is not None and _lost_reply(db, settings, now, row):
        # The phone never got the token that replaced this one (a lost reply on a weak
        # network). Retire that unused token and issue another. The grace stays counted from
        # the first swap, and the old token now points at the newest one, so retries work.
        replacement = db.get(RefreshToken, row.replaced_by_id)
        user = db.get(User, row.user_id)
        if replacement is not None:  # always true: checked by _lost_reply
            replacement.revoked_at = now
        if user is None:
            db.commit()
            raise AuthError("refresh token is invalid or expired")
        swapped_at = row.revoked_at
        pair = issue_tokens(db, settings, now, user, replaces=row)
        row.revoked_at = swapped_at
        db.commit()
        log.info("refresh token reused within grace user_id=%s", row.user_id)
        return pair
    if row.revoked_at is not None:
        # A used token came back: assume it was stolen and sign the user out everywhere.
        db.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == row.user_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now)
        )
        db.commit()
        log.warning("refresh token reuse detected user_id=%s", row.user_id)
        raise AuthError("refresh token is invalid or expired")

    user = db.get(User, row.user_id)
    if user is None:
        row.revoked_at = now
        db.commit()
        raise AuthError("refresh token is invalid or expired")
    return issue_tokens(db, settings, now, user, replaces=row)


def _lost_reply(db: Session, settings: Settings, now: datetime, row: RefreshToken) -> bool:
    """True if `row` was swapped moments ago and its replacement was never used."""
    if row.replaced_by_id is None or row.revoked_at is None:
        return False  # revoked for another reason (e.g. suspected theft)
    if now - row.revoked_at > timedelta(seconds=settings.refresh_reuse_grace_seconds):
        return False
    replacement = db.get(RefreshToken, row.replaced_by_id, with_for_update=True)
    return replacement is not None and replacement.revoked_at is None
