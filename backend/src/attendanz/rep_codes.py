"""One-time class rep codes (ADR 0013).

The project admin issues a code per class (department + entry year) with
`scripts/rep_codes.py` and hands it to the rep privately. A student whose email matches
that class enters it in the app and becomes (or takes over as) the class rep.

Codes look like `EEG25-K7QM-4XHD`: the class for humans, then 40 random bits. Only an HMAC
of the code is stored. Each code works once, expires, and a newer code for the same class
replaces any unused older one.
"""

import hashlib
import hmac
import re
import secrets
from datetime import datetime, timedelta

from sqlalchemy import func, select, update
from sqlalchemy.orm import Session

from attendanz.config import Settings
from attendanz.models import (
    ClassRole,
    ClassRoleRow,
    RepCode,
    RepCodeAttempt,
    SchoolClass,
    User,
    UserRole,
)

ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"  # Crockford base32: no I, L, O, U
RANDOM_CHARS = 8  # 40 bits
CODE_DAYS = 30
MAX_FAILURES_PER_HOUR = 5

_CLASS = re.compile(r"^([A-Za-z]{3})/(\d{4})$")


class RepCodeError(Exception):
    pass


class TooManyTries(RepCodeError):
    pass


def parse_class(text: str) -> tuple[str, int]:
    """'EEG/2025' -> ('EEG', 2025)."""
    m = _CLASS.match(text.strip())
    if not m:
        raise ValueError(f"expected DEPT/YEAR like EEG/2025, got {text!r}")
    return m.group(1).upper(), int(m.group(2))


def _key(settings: Settings) -> bytes:
    return hmac.new(
        settings.jwt_secret.get_secret_value().encode(), b"attendanz rep code key", hashlib.sha256
    ).digest()


def normalise(code: str) -> str:
    """Forgiving entry: case, spaces and dashes ignored; O->0, I/L->1."""
    raw = re.sub(r"[\s-]", "", code.upper())
    return raw.translate(str.maketrans("OIL", "011"))


def _hash(settings: Settings, code: str) -> bytes:
    return hmac.new(_key(settings), normalise(code).encode(), hashlib.sha256).digest()


def issue(db: Session, settings: Settings, now: datetime, dept: str, year: int) -> str:
    """A new code for the class; any unused older one stops working. Caller commits."""
    db.execute(
        update(RepCode)
        .where(
            RepCode.dept == dept,
            RepCode.entry_year == year,
            RepCode.used_at.is_(None),
            RepCode.revoked_at.is_(None),
        )
        .values(revoked_at=now)
    )
    tail = "".join(secrets.choice(ALPHABET) for _ in range(RANDOM_CHARS))
    code = f"{dept}{year % 100:02d}-{tail[:4]}-{tail[4:]}"
    db.add(
        RepCode(
            dept=dept,
            entry_year=year,
            code_hash=_hash(settings, code),
            created_at=now,
            expires_at=now + timedelta(days=CODE_DAYS),
        )
    )
    return code


def claim(db: Session, settings: Settings, now: datetime, user: User, code: str) -> SchoolClass:
    """Make `user` the rep of their class. Creates the class on first use; otherwise the
    previous rep becomes an ordinary member (assistants stay). Caller commits."""
    failures = db.scalar(
        select(func.count())
        .select_from(RepCodeAttempt)
        .where(
            RepCodeAttempt.user_id == user.id, RepCodeAttempt.created_at > now - timedelta(hours=1)
        )
    )
    if (failures or 0) >= MAX_FAILURES_PER_HOUR:
        raise TooManyTries("too many wrong codes; try again in an hour")

    row = db.scalar(
        select(RepCode).where(RepCode.code_hash == _hash(settings, code)).with_for_update()
    )
    usable = (
        row is not None
        and row.used_at is None
        and row.revoked_at is None
        and row.expires_at > now
        and user.role is UserRole.STUDENT
        and (row.dept, row.entry_year) == (user.dept, user.entry_year)
    )
    if not usable or row is None:
        db.add(RepCodeAttempt(user_id=user.id, created_at=now))
        db.commit()  # the failure must count even though the request fails
        raise RepCodeError("that code is not valid for your class")

    klass = db.scalar(
        select(SchoolClass)
        .where(SchoolClass.dept == row.dept, SchoolClass.entry_year == row.entry_year)
        .with_for_update()
    )
    if klass is None:
        klass = SchoolClass(
            dept=row.dept, entry_year=row.entry_year, name=f"{row.dept} {row.entry_year}"
        )
        db.add(klass)
        db.flush()
    old = db.scalar(
        select(ClassRoleRow).where(
            ClassRoleRow.class_id == klass.id, ClassRoleRow.role == ClassRole.REP
        )
    )
    if old is not None and old.user_id != user.id:
        db.delete(old)
        db.flush()
    mine = db.get(ClassRoleRow, (klass.id, user.id))
    if mine is None:
        db.add(ClassRoleRow(class_id=klass.id, user_id=user.id, role=ClassRole.REP))
    else:
        mine.role = ClassRole.REP
    row.used_at = now
    row.used_by = user.id
    return klass
