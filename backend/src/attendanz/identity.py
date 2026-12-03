"""Classifies school emails and derives the matric number (ADR 0002).

The patterns come from settings because the real university formats are not known yet.
"""

import re
from dataclasses import dataclass
from functools import lru_cache
from typing import Literal

from attendanz.config import Settings

Kind = Literal["student", "staff"]


class UnrecognisedEmail(ValueError):
    pass


@dataclass(frozen=True)
class Identity:
    email: str
    kind: Kind
    matric_no: str | None


def normalise_email(email: str) -> str:
    return email.strip().lower()


@lru_cache(maxsize=8)
def _compile(pattern: str) -> re.Pattern[str]:
    compiled = re.compile(pattern, re.IGNORECASE)
    if "matric" not in compiled.groupindex:
        raise ValueError("student_email_pattern must contain a named group 'matric'")
    return compiled


def classify_email(email: str, settings: Settings) -> Identity:
    email = normalise_email(email)
    if email.count("@") != 1:
        raise UnrecognisedEmail("not an email address")

    match = _compile(settings.student_email_pattern).fullmatch(email)
    if match:
        return Identity(email=email, kind="student", matric_no=match.group("matric").upper())

    domain = email.rsplit("@", 1)[1]
    if domain in {d.lower() for d in settings.staff_email_domains}:
        return Identity(email=email, kind="staff", matric_no=None)

    raise UnrecognisedEmail("not a recognised school email")
