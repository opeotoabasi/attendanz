"""The admin password and who may ask for the stats screen (ADR 0035).

Two locks: the account must be on the server's list (`admin_emails`), and it must give the
admin password. A correct password buys a short pass (a token of a different type from the
sign-in token). Wrong passwords are counted per account and lock it out for a while.

The password itself is never stored or logged: only a salted scrypt hash, in the host's
settings. `scripts/admin_password.py` makes the hash.
"""

import base64
import hashlib
import hmac
import os
from datetime import datetime, timedelta

from sqlalchemy import delete, func, select
from sqlalchemy.orm import Session

from attendanz.auth.tokens import issue_admin_pass
from attendanz.config import Settings
from attendanz.models import AdminAttempt, User

# scrypt with the "interactive" cost (16 MiB of memory); the numbers are kept inside each hash
# so they can change later without breaking the stored one.
SCRYPT_N = 2**14
SCRYPT_R = 8
SCRYPT_P = 1
KEY_BYTES = 32
MIN_LENGTH = 12


class NotAdmin(Exception):
    """Not on the list, or the screen is off. Callers answer "not found"."""


class WrongPassword(Exception):
    pass


class Locked(Exception):
    pass


def _b64(raw: bytes) -> str:
    return base64.b64encode(raw).decode("ascii")


def _scrypt(password: str, salt: bytes, n: int, r: int, p: int) -> bytes:
    return hashlib.scrypt(
        password.encode("utf-8"), salt=salt, n=n, r=r, p=p, dklen=KEY_BYTES, maxmem=256 * n * r
    )


def hash_password(password: str, *, salt: bytes | None = None) -> str:
    salt = salt if salt is not None else os.urandom(16)
    key = _scrypt(password, salt, SCRYPT_N, SCRYPT_R, SCRYPT_P)
    return f"scrypt${SCRYPT_N}${SCRYPT_R}${SCRYPT_P}${_b64(salt)}${_b64(key)}"


def verify_password(password: str, stored: str) -> bool:
    """False for a wrong password and for a stored value that is not a hash we made."""
    try:
        scheme, n, r, p, salt, key = stored.split("$")
        if scheme != "scrypt":
            return False
        expected = base64.b64decode(key, validate=True)
        got = _scrypt(password, base64.b64decode(salt, validate=True), int(n), int(r), int(p))
    except ValueError:
        return False
    return hmac.compare_digest(got, expected)


def is_admin(settings: Settings, user: User) -> bool:
    return bool(settings.admin_password_hash.get_secret_value()) and (
        user.email.lower() in settings.admin_emails
    )


def unlock(db: Session, settings: Settings, now: datetime, user: User, password: str) -> str:
    """Check the password and return the admin pass. Caller commits."""
    if not is_admin(settings, user):
        raise NotAdmin
    # One attempt at a time per account, so a burst of parallel guesses cannot all be counted
    # before any of them is recorded.
    db.execute(select(User.id).where(User.id == user.id).with_for_update())
    db.execute(delete(AdminAttempt).where(AdminAttempt.created_at < now - timedelta(days=1)))
    failures = db.scalar(
        select(func.count())
        .select_from(AdminAttempt)
        .where(
            AdminAttempt.user_id == user.id,
            AdminAttempt.created_at > now - timedelta(minutes=settings.admin_lockout_minutes),
        )
    )
    if (failures or 0) >= settings.admin_max_failures:
        db.commit()
        raise Locked
    if not verify_password(password, settings.admin_password_hash.get_secret_value()):
        db.add(AdminAttempt(user_id=user.id, created_at=now))
        db.commit()  # the failure must count even though the request fails
        raise WrongPassword
    db.execute(delete(AdminAttempt).where(AdminAttempt.user_id == user.id))
    return issue_admin_pass(user, settings, now)
