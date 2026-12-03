"""Rotating session token (docs/token-spec.md, section 2).

token = HMAC-SHA256(session_secret, session_id_bytes(16) || window(uint64 BE))[0:10]
window = floor(unix_seconds / WINDOW_SECONDS)

Pure functions only: no database, no clock. Callers pass the time in.
"""

import hashlib
import hmac
import uuid
from datetime import datetime

WINDOW_SECONDS = 15
TOKEN_BYTES = 10
SECRET_BYTES = 32
WINDOW_TOLERANCE = 1  # accept the current window +/- 1


def window_at(instant: datetime) -> int:
    if instant.tzinfo is None:
        raise ValueError("window_at needs a timezone-aware datetime")
    return int(instant.timestamp()) // WINDOW_SECONDS


def window_at_ms(unix_ms: int) -> int:
    return (unix_ms // 1000) // WINDOW_SECONDS


def derive_token(secret: bytes, session_id: uuid.UUID, window: int) -> bytes:
    if len(secret) != SECRET_BYTES:
        raise ValueError("session secret must be 32 bytes")
    if window < 0:
        raise ValueError("window must be non-negative")
    msg = session_id.bytes + window.to_bytes(8, "big")
    return hmac.new(secret, msg, hashlib.sha256).digest()[:TOKEN_BYTES]


def token_matches(secret: bytes, session_id: uuid.UUID, window: int, token: bytes) -> bool:
    """Constant-time check that `token` is the token for exactly `window`."""
    if len(token) != TOKEN_BYTES or window < 0:
        return False
    return hmac.compare_digest(derive_token(secret, session_id, window), token)


def is_fresh(window: int, now: datetime) -> bool:
    """True if `window` is within +/- WINDOW_TOLERANCE of the window containing `now`."""
    return abs(window - window_at(now)) <= WINDOW_TOLERANCE


def window_in_session(window: int, starts_at: datetime, ends_at: datetime) -> bool:
    """True if `window` lies inside the session's lifetime, allowing one window either side."""
    return (
        window_at(starts_at) - WINDOW_TOLERANCE <= window <= window_at(ends_at) + WINDOW_TOLERANCE
    )
