import logging
from typing import Literal

from fastapi import APIRouter, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import select

from attendanz.auth import service
from attendanz.demo import is_demo
from attendanz.deps import DB, AppClock, AppMailer, AppSecretBox, AppSettings, CurrentUser
from attendanz.identity import UnrecognisedEmail, classify_email, parse_matric
from attendanz.mailer import MailerError
from attendanz.models import EnrolmentPhoto, JoinRequest, PhotoStatus, SchoolClass
from attendanz.selfies import decode_jpeg, photo_aad

log = logging.getLogger(__name__)

router = APIRouter(prefix="/auth", tags=["auth"])


class RequestCodeIn(BaseModel):
    email: str = Field(max_length=320)
    # Asking to join with an address outside the school (ADR 0027).
    no_school_email: bool = False


class JoinIn(BaseModel):
    email: str = Field(max_length=320)
    code: str = Field(pattern=r"^\d{6}$")
    consent: bool = False
    name: str = Field(min_length=2, max_length=100)
    matric_no: str = Field(max_length=20)
    photo: str  # base64 JPEG: the rep compares it with the face they know


class VerifyCodeIn(BaseModel):
    email: str = Field(max_length=320)
    code: str = Field(pattern=r"^\d{6}$")
    consent: bool = False


class RefreshIn(BaseModel):
    refresh_token: str = Field(max_length=200)


class TokensOut(BaseModel):
    access_token: str
    refresh_token: str
    token_type: Literal["bearer"] = "bearer"  # noqa: S105 (not a secret)
    expires_in: int


class MeOut(BaseModel):
    id: str
    email: str
    matric_no: str | None
    name: str | None
    role: str
    # False if they agreed to an older text: the app asks again before using the
    # microphone or camera (ADR 0019).
    consent_current: bool
    consent_policy_version: str
    # True until a class rep approves an account with no school email.
    waiting_for_rep: bool
    # In a demo class: may switch between student and rep, and add someone (ADR 0031).
    demo: bool = False


def _tokens(pair: service.TokenPair) -> TokensOut:
    return TokensOut(
        access_token=pair.access_token,
        refresh_token=pair.refresh_token,
        expires_in=pair.expires_in,
    )


@router.post("/request-code", status_code=status.HTTP_202_ACCEPTED)
def request_code(
    body: RequestCodeIn, db: DB, settings: AppSettings, clock: AppClock, mailer: AppMailer
) -> dict[str, str]:
    try:
        service.request_code(db, settings, mailer, clock.now(), body.email, body.no_school_email)
    except UnrecognisedEmail:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "use your school email address") from None
    except service.RateLimited as exc:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, str(exc)) from None
    except MailerError:
        raise HTTPException(
            status.HTTP_503_SERVICE_UNAVAILABLE, "could not send the code; try again shortly"
        ) from None
    return {"status": "sent"}


@router.post("/verify-code")
def verify_code(body: VerifyCodeIn, db: DB, settings: AppSettings, clock: AppClock) -> TokensOut:
    now = clock.now()
    try:
        user = service.verify_code(db, settings, now, body.email, body.code, body.consent)
    except UnrecognisedEmail:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "use your school email address") from None
    except service.ConsentRequired as exc:
        raise HTTPException(
            status.HTTP_428_PRECONDITION_REQUIRED,
            {
                "error": "consent_required",
                "message": str(exc),
                "policy_version": settings.consent_policy_version,
            },
        ) from None
    except service.AuthError as exc:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, str(exc)) from None
    return _tokens(service.issue_tokens(db, settings, now, user))


@router.post("/join", status_code=status.HTTP_201_CREATED)
def join(
    body: JoinIn, db: DB, settings: AppSettings, clock: AppClock, box: AppSecretBox
) -> TokensOut:
    """Sign up with no school email. The account can do nothing until the class rep approves
    it (ADR 0027)."""
    now = clock.now()
    if not body.consent:
        raise HTTPException(status.HTTP_428_PRECONDITION_REQUIRED, "consent is required")
    try:
        classify_email(body.email, settings)
    except UnrecognisedEmail:
        pass
    else:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "that is a school email: sign in with it")
    name = " ".join(body.name.split())
    try:
        matric_no, dept, year = parse_matric(body.matric_no)
        jpeg = decode_jpeg(body.photo)
    except ValueError as exc:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, str(exc)) from None
    if len(name) < 2:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "give your full name")
    if not db.scalar(
        select(SchoolClass.id).where(SchoolClass.dept == dept, SchoolClass.entry_year == year)
    ):
        raise HTTPException(
            status.HTTP_409_CONFLICT, f"{dept} {year} has no class rep on Attendanz yet"
        )
    try:
        user = service.join(db, settings, now, body.email, body.code, name, matric_no)
    except UnrecognisedEmail:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "not an email address") from None
    except service.AuthError as exc:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, str(exc)) from None
    db.add(
        EnrolmentPhoto(
            user_id=user.id,
            data_enc=box.seal(jpeg, photo_aad(user.id)),
            status=PhotoStatus.PENDING,
            submitted_at=now,
        )
    )
    log.info("join request user_id=%s", user.id)
    return _tokens(service.issue_tokens(db, settings, now, user))


@router.post("/refresh")
def refresh(body: RefreshIn, db: DB, settings: AppSettings, clock: AppClock) -> TokensOut:
    try:
        pair = service.rotate_refresh_token(db, settings, clock.now(), body.refresh_token)
    except service.AuthError as exc:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, str(exc)) from None
    return _tokens(pair)


class UpdateMeIn(BaseModel):
    # The suggested name comes from the email (identity.name_hint); the person can change it.
    name: str = Field(min_length=1, max_length=100)


def _me(db: DB, user: CurrentUser, settings: AppSettings) -> MeOut:
    return MeOut(
        waiting_for_rep=user.dept is None and db.get(JoinRequest, user.id) is not None,
        demo=is_demo(user),
        id=str(user.id),
        email=user.email,
        matric_no=user.matric_no,
        name=user.name,
        role=user.role.value,
        consent_current=user.consent_version == settings.consent_policy_version,
        consent_policy_version=settings.consent_policy_version,
    )


@router.get("/me")
def me(user: CurrentUser, db: DB, settings: AppSettings) -> MeOut:
    return _me(db, user, settings)


class ConsentIn(BaseModel):
    accept: bool
    # The version of the text the person was shown; refused if it is not the current one.
    policy_version: str = Field(max_length=64)


@router.post("/consent")
def give_consent(
    body: ConsentIn, user: CurrentUser, db: DB, settings: AppSettings, clock: AppClock
) -> MeOut:
    """Agree to the current consent text after it changed (the first agreement is given at
    sign-in). Saying no is not recorded: the app just does not use the new features."""
    if not body.accept:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "consent was not given")
    if body.policy_version != settings.consent_policy_version:
        raise HTTPException(
            status.HTTP_409_CONFLICT, "the consent text changed; reload and read it"
        )
    user.consent_at = clock.now()
    user.consent_version = settings.consent_policy_version
    db.commit()
    log.info("consent given user_id=%s version=%s", user.id, user.consent_version)
    return _me(db, user, settings)


@router.patch("/me")
def update_me(body: UpdateMeIn, user: CurrentUser, db: DB, settings: AppSettings) -> MeOut:
    name = " ".join(body.name.split())
    if not name:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "name must not be blank")
    user.name = name
    db.commit()
    return _me(db, user, settings)
