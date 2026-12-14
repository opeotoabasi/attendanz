"""Trying Attendanz without a school email (ADR 0031)."""

import logging

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz import demo
from attendanz.api.auth import TokensOut, _tokens
from attendanz.api.classes import ClassOut, class_out
from attendanz.auth import service
from attendanz.deps import DB, AppClock, AppMailer, AppSecretBox, AppSettings, CurrentUser
from attendanz.identity import UnrecognisedEmail, check_any_email, classify_email
from attendanz.mailer import MailerError
from attendanz.models import ClassRole, ClassRoleRow, User, UserRole

log = logging.getLogger(__name__)

router = APIRouter(prefix="/demo", tags=["demo"])


class EmailIn(BaseModel):
    email: str = Field(max_length=320)


class StartIn(BaseModel):
    email: str = Field(max_length=320)
    code: str = Field(pattern=r"^\d{6}$")
    name: str = Field(min_length=2, max_length=100)
    consent: bool = False


class RoleIn(BaseModel):
    rep: bool


def _refuse(message: str, code: int = status.HTTP_409_CONFLICT) -> HTTPException:
    return HTTPException(code, message)


def _address(db: DB, settings: AppSettings, email: str) -> str:
    """An address the demo may use: not a school one, and not somebody's real account."""
    if not settings.demo_enabled:
        raise _refuse("The demo is switched off.", status.HTTP_404_NOT_FOUND)
    try:
        address = check_any_email(email)
    except UnrecognisedEmail:
        raise _refuse("That is not an email address.", status.HTTP_400_BAD_REQUEST) from None
    try:
        classify_email(address, settings)
    except UnrecognisedEmail:
        pass
    else:
        raise _refuse("You have a school email: sign in with it instead.")
    known = db.scalar(select(User).where(User.email == address))
    if known is not None and not demo.is_demo(known):
        raise _refuse("That email already has an account: sign in with it instead.")
    return address


@router.post("/request-code", status_code=status.HTTP_202_ACCEPTED)
def request_code(
    body: EmailIn, db: DB, settings: AppSettings, clock: AppClock, mailer: AppMailer
) -> dict[str, str]:
    now = clock.now()
    demo.purge(db, now)  # nothing is scheduled yet, so old demos go when a new one starts
    db.commit()
    address = _address(db, settings, body.email)
    try:
        service.request_code(db, settings, mailer, now, address, joining=True)
    except service.RateLimited as exc:
        raise _refuse(str(exc), status.HTTP_429_TOO_MANY_REQUESTS) from None
    except MailerError:
        raise _refuse(
            "Could not send the code. Try again shortly.", status.HTTP_503_SERVICE_UNAVAILABLE
        ) from None
    return {"status": "sent"}


@router.post("/start", status_code=status.HTTP_201_CREATED)
def start(
    body: StartIn, db: DB, settings: AppSettings, clock: AppClock, box: AppSecretBox
) -> TokensOut:
    """Check the code, then make the demo class (or take the place held in one)."""
    now = clock.now()
    address = _address(db, settings, body.email)
    name = " ".join(body.name.split())
    if len(name) < 2:
        raise _refuse("Give your name.", status.HTTP_422_UNPROCESSABLE_CONTENT)
    try:
        otp = service._check_code(db, settings, now, address, body.code)
    except service.AuthError as exc:
        raise _refuse(str(exc), status.HTTP_401_UNAUTHORIZED) from None
    user = db.scalar(select(User).where(User.email == address).with_for_update())
    if user is None or user.consent_at is None:
        if not body.consent:
            raise _refuse("Consent is required.", status.HTTP_428_PRECONDITION_REQUIRED)
        if user is None:
            user = User(email=address, name=name, role=UserRole.STUDENT)
            try:
                demo.create_class(db, box, user, now)
            except demo.DemoError as exc:
                raise _refuse(str(exc), status.HTTP_429_TOO_MANY_REQUESTS) from None
        user.name = user.name or name
        user.consent_at = now
        user.consent_version = settings.consent_policy_version
    otp.used_at = now
    db.commit()
    log.info("demo sign in user_id=%s", user.id)
    return _tokens(service.issue_tokens(db, settings, now, user))


@router.post("/role")
def choose_role(body: RoleIn, user: CurrentUser, db: DB) -> ClassOut:
    """In the demo you may be the class rep or a student, and change your mind."""
    try:
        klass = demo.class_of_demo(db, user)
    except demo.DemoError as exc:
        raise _refuse(str(exc), status.HTTP_403_FORBIDDEN) from None
    demo.set_rep(db, klass, user, body.rep)
    db.commit()
    return class_out(db, klass, user)


@router.post("/invite", status_code=status.HTTP_201_CREATED)
def invite(
    body: EmailIn, user: CurrentUser, db: DB, settings: AppSettings, clock: AppClock
) -> dict[str, str]:
    """The demo rep holds a place for a second person. No email is sent to them: they are
    told to open the app and try the demo with this address."""
    try:
        klass = demo.class_of_demo(db, user)
    except demo.DemoError as exc:
        raise _refuse(str(exc), status.HTTP_403_FORBIDDEN) from None
    row = db.get(ClassRoleRow, (klass.id, user.id))
    if row is None or row.role is not ClassRole.REP:
        raise _refuse("Become the class rep first.", status.HTTP_403_FORBIDDEN)
    address = _address(db, settings, body.email)
    try:
        demo.invite(db, klass, address, clock.now())
    except demo.DemoError as exc:
        raise _refuse(str(exc)) from None
    db.commit()
    return {"email": address}
