"""Logging setup with redaction.

Rule from CLAUDE.md: never log tokens, keys, signatures or selfies. This filter is a
safety net; code should still avoid passing such values to the logger at all.
"""

import logging
import re

# Field names whose values must never reach a log line.
SENSITIVE_KEYS = (
    "token",
    "secret",
    "password",
    "signature",
    "public_key",
    "private_key",
    "nonce",
    "authorization",
    "otp",
    "code",
    "selfie",
)

REDACTED = "[REDACTED]"

_KEYS = "|".join(SENSITIVE_KEYS)
# key=value, key: value, "key": "value" (the key may have a prefix/suffix, e.g. session_secret)
_PATTERN = re.compile(
    rf"""(?P<key>["']?\w*(?:{_KEYS})\w*["']?\s*[:=]\s*)(?P<val>"[^"]*"|'[^']*'|[^\s,;}}&]+)""",
    re.IGNORECASE,
)
_BEARER = re.compile(r"(Bearer\s+)[A-Za-z0-9._~+/=-]+", re.IGNORECASE)


def redact(text: str) -> str:
    text = _BEARER.sub(rf"\1{REDACTED}", text)
    return _PATTERN.sub(lambda m: f"{m.group('key')}{REDACTED}", text)


def _redact_value(value: object) -> object:
    if isinstance(value, dict):
        return {
            k: REDACTED if any(s in str(k).lower() for s in SENSITIVE_KEYS) else _redact_value(v)
            for k, v in value.items()
        }
    if isinstance(value, str):
        return redact(value)
    return value


class RedactingFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        record.msg = redact(str(record.msg))
        if isinstance(record.args, dict):
            record.args = _redact_value(record.args)  # type: ignore[assignment]
        elif record.args:
            record.args = tuple(_redact_value(a) for a in record.args)
        return True


class _AttendanzHandler(logging.StreamHandler):  # type: ignore[type-arg]
    """Marker type so configure_logging can replace only its own handler."""


def configure_logging(level: str = "INFO") -> None:
    """Install one redacting stderr handler on the root logger. Safe to call repeatedly;
    leaves other handlers (uvicorn's, pytest's) alone."""
    root = logging.getLogger()
    for h in [h for h in root.handlers if isinstance(h, _AttendanzHandler)]:
        root.removeHandler(h)
    handler = _AttendanzHandler()
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s %(message)s"))
    handler.addFilter(RedactingFilter())
    root.addHandler(handler)
    root.setLevel(level)
