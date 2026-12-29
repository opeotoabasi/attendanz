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


def _decode(token: str, settings: Settings, now: datetime, typ: str) -> str:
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
    if claims.get("typ") != typ or int(claims["exp"]) <= ts or int(claims["iat"]) > ts + leeway:
        raise InvalidAccessToken
    return str(claims["sub"])


def decode_access_token(token: str, settings: Settings, now: datetime) -> str:
    return _decode(token, settings, now, "access")


def issue_admin_pass(user: User, settings: Settings, now: datetime) -> str:
    """The short pass a correct admin password buys (ADR 0035). It is a different token type,
    so it never works as an access token, and an access token never works as an admin pass."""
    claims = {
        "sub": str(user.id),
        "typ": "admin",
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(minutes=settings.admin_pass_minutes)).timestamp()),
    }
    return jwt.encode(claims, settings.jwt_secret.get_secret_value(), algorithm=ALGORITHM)


def decode_admin_pass(token: str, settings: Settings, now: datetime) -> str:
    return _decode(token, settings, now, "admin")


def new_refresh_token() -> tuple[str, bytes]:
    """Return (token for the client, hash to store)."""
    token = secrets.token_urlsafe(32)
    return token, hash_refresh_token(token)


def hash_refresh_token(token: str) -> bytes:
    return hashlib.sha256(token.encode("utf-8")).digest()
