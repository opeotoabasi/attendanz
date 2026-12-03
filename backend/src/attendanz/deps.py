"""FastAPI dependencies: settings, clock, mailer and the signed-in user."""

import uuid
from typing import Annotated

from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session

from attendanz.auth.tokens import InvalidAccessToken, decode_access_token
from attendanz.clock import Clock
from attendanz.config import Settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.db import get_db
from attendanz.mailer import Mailer
from attendanz.models import User, UserRole


def get_app_settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def get_clock(request: Request) -> Clock:
    clock: Clock = request.app.state.clock
    return clock


def get_mailer(request: Request) -> Mailer:
    mailer: Mailer = request.app.state.mailer
    return mailer


def get_secretbox(request: Request) -> SecretBox:
    box: SecretBox = request.app.state.secretbox
    return box


def get_attestation_roots(request: Request) -> frozenset[bytes]:
    roots: frozenset[bytes] = request.app.state.attestation_roots
    return roots


DB = Annotated[Session, Depends(get_db)]
AppSettings = Annotated[Settings, Depends(get_app_settings)]
AppClock = Annotated[Clock, Depends(get_clock)]
AppMailer = Annotated[Mailer, Depends(get_mailer)]
AppSecretBox = Annotated[SecretBox, Depends(get_secretbox)]
AttestationRoots = Annotated[frozenset[bytes], Depends(get_attestation_roots)]

_bearer = HTTPBearer(auto_error=False)


def _unauthorised(detail: str = "not signed in") -> HTTPException:
    return HTTPException(
        status.HTTP_401_UNAUTHORIZED, detail, headers={"WWW-Authenticate": "Bearer"}
    )


def get_current_user(
    db: DB,
    settings: AppSettings,
    clock: AppClock,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> User:
    if creds is None:
        raise _unauthorised()
    try:
        user_id = decode_access_token(creds.credentials, settings, clock.now())
    except InvalidAccessToken:
        raise _unauthorised("invalid or expired access token") from None
    user = db.get(User, uuid.UUID(user_id))
    if user is None:
        raise _unauthorised()
    return user


CurrentUser = Annotated[User, Depends(get_current_user)]


def require_student(user: CurrentUser) -> User:
    if user.role is not UserRole.STUDENT:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "students only")
    return user


Student = Annotated[User, Depends(require_student)]
