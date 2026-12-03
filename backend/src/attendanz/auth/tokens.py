"""Access tokens (short-lived JWT) and refresh tokens (random, stored hashed, rotated)."""

import hashlib
import secrets
from datetime import datetime, timedelta

import jwt

from attendanz.config import Settings
from attendanz.models import User

ALGORITHM = "HS256"


class InvalidAccessToken(Exception):
    pass


def issue_access_token(user: User, settings: Settings, now: datetime) -> str:
    claims = {
        "sub": str(user.id),
        "role": user.role.value,
        "typ": "access",
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(minutes=settings.access_token_minutes)).timestamp()),
    }
    return jwt.encode(claims, settings.jwt_secret.get_secret_value(), algorithm=ALGORITHM)


def decode_access_token(token: str, settings: Settings, now: datetime) -> str:
    """Return the user id.

    Time claims are checked against the app clock, not the system clock (PyJWT's own
    checks use the system clock), so tests can control time.
    """
    try:
        claims = jwt.decode(
            token,
            settings.jwt_secret.get_secret_value(),
            algorithms=[ALGORITHM],
            options={
                "verify_exp": False,
                "verify_iat": False,
                "verify_nbf": False,
                "require": ["sub", "exp", "iat", "typ"],
            },
        )
    except jwt.PyJWTError as exc:
        raise InvalidAccessToken from exc
    ts = int(now.timestamp())
    leeway = 30  # seconds of clock skew tolerated on "issued at"
    if (
        claims.get("typ") != "access"
        or int(claims["exp"]) <= ts
        or int(claims["iat"]) > ts + leeway
    ):
        raise InvalidAccessToken
    return str(claims["sub"])


def new_refresh_token() -> tuple[str, bytes]:
    """Return (token for the client, hash to store)."""
    token = secrets.token_urlsafe(32)
    return token, hash_refresh_token(token)


def hash_refresh_token(token: str) -> bytes:
    return hashlib.sha256(token.encode("utf-8")).digest()
