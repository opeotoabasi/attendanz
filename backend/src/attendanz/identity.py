"""Classifies school emails and derives the matric number and a first guess at the
person's name (ADR 0002).

The student email pattern comes from settings. Its named groups give the matric number:
either one group "matric", or groups put together by `matric_format`
(e.g. "{dept}/{year}/{serial}"). An optional group "name" is the free-form part before the
matric number; its last word becomes the suggested display name, which the person can
change.
"""

import re
import string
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
    name_hint: str | None = None
    # The student's class (ADR 0013), when the pattern has "dept" and "year" groups.
    dept: str | None = None
    entry_year: int | None = None


def normalise_email(email: str) -> str:
    return email.strip().lower()


@lru_cache(maxsize=8)
def _compile(pattern: str, matric_format: str) -> re.Pattern[str]:
    compiled = re.compile(pattern, re.IGNORECASE)
    fields = {f for _, f, _, _ in string.Formatter().parse(matric_format) if f}
    if "matric" not in compiled.groupindex and (
        not fields or not fields <= compiled.groupindex.keys()
    ):
        raise ValueError(
            "student_email_pattern needs a named group 'matric', or the groups that "
            f"matric_format uses ({matric_format!r})"
        )
    return compiled


def _matric(match: re.Match[str], matric_format: str) -> str:
    if "matric" in match.re.groupindex:
        return match.group("matric").upper()
    return matric_format.format(**match.groupdict()).upper()


def _name_hint(match: re.Match[str]) -> str | None:
    """'o.edet' -> 'Edet': the last word of two or more letters, if any."""
    raw = match.groupdict().get("name") or ""
    words = [w for w in re.split(r"[^a-z]+", raw.lower()) if len(w) >= 2]
    return words[-1].capitalize() if words else None


_MATRIC = re.compile(r"^([A-Z]{3})/(\d{4})/(\d{3})$")
_ANY_EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


def parse_matric(text: str) -> tuple[str, str, int]:
    """'eeg/2025/045' -> ('EEG/2025/045', 'EEG', 2025). Typed only by people with no school
    email (ADR 0027)."""
    m = _MATRIC.match(re.sub(r"\s", "", text).upper())
    if not m:
        raise ValueError("type the matric number like EEG/2025/045")
    return m.group(0), m.group(1), int(m.group(2))


def check_any_email(email: str) -> str:
    email = normalise_email(email)
    if len(email) > 320 or not _ANY_EMAIL.match(email):
        raise UnrecognisedEmail("not an email address")
    return email


def classify_email(email: str, settings: Settings) -> Identity:
    email = normalise_email(email)
    if email.count("@") != 1:
        raise UnrecognisedEmail("not an email address")

    match = _compile(settings.student_email_pattern, settings.matric_format).fullmatch(email)
    if match:
        return Identity(
            email=email,
            kind="student",
            matric_no=_matric(match, settings.matric_format),
            name_hint=_name_hint(match),
            dept=(match.groupdict().get("dept") or "").upper() or None,
            entry_year=int(y) if (y := match.groupdict().get("year")) else None,
        )

    domain = email.rsplit("@", 1)[1]
    if domain in {d.lower() for d in settings.staff_email_domains}:
        return Identity(email=email, kind="staff", matric_no=None)

    raise UnrecognisedEmail("not a recognised school email")
