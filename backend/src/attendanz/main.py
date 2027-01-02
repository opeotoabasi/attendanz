import base64
import logging
import os
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI
from sqlalchemy import Engine, create_engine
from sqlalchemy.orm import sessionmaker

from attendanz.api import (
    admin,
    auth,
    checkins,
    classes,
    code_page,
    courses,
    demo,
    devices,
    download,
    health,
    invite,
    notifications,
    payments,
    photos,
    privacy,
    register,
    reviews,
    sessions,
    timetable,
)
from attendanz.attestation import google_roots
from attendanz.clock import Clock, SystemClock
from attendanz.config import Settings, get_settings
from attendanz.crypto.secretbox import SecretBox
from attendanz.limits import ConcurrencyLimit
from attendanz.logging import configure_logging
from attendanz.mailer import BrevoApiMailer, ConsoleMailer, Mailer, SmtpMailer
from attendanz.metrics import RequestTimings, TimingMiddleware
from attendanz.notifier import FcmNotifier, NoNotifier, Notifier
from attendanz.novac import HttpNovac, Novac

log = logging.getLogger(__name__)


def create_app(
    settings: Settings | None = None,
    *,
    clock: Clock | None = None,
    mailer: Mailer | None = None,
    notifier: Notifier | None = None,
    engine: Engine | None = None,
    attestation_roots: frozenset[bytes] | None = None,
    novac: Novac | None = None,
) -> FastAPI:
    settings = settings or get_settings()
    configure_logging(settings.log_level)

    if mailer is None:
        if settings.brevo_api_key.get_secret_value():
            mailer = BrevoApiMailer(
                settings.brevo_api_key.get_secret_value(),
                settings.mail_from,
                code_minutes=settings.otp_minutes,
                public_url=settings.public_url,
            )
        elif settings.smtp_host:
            mailer = SmtpMailer(
                settings.smtp_host,
                settings.smtp_port,
                settings.smtp_username,
                settings.smtp_password.get_secret_value(),
                settings.mail_from,
                code_minutes=settings.otp_minutes,
                public_url=settings.public_url,
            )
        elif settings.env == "production":
            raise RuntimeError(
                "no email provider configured (ATTENDANZ_SMTP_HOST or ATTENDANZ_BREVO_API_KEY)"
            )
        else:
            mailer = ConsoleMailer()

    if notifier is None:
        notifier = (
            FcmNotifier(Path(settings.fcm_credentials_file))
            if settings.fcm_credentials_file
            else NoNotifier()
        )

    key_b64 = settings.session_secret_key.get_secret_value()
    if key_b64:
        box = SecretBox(base64.b64decode(key_b64))
    else:
        # Allowed outside production only (Settings enforces it). Sessions started before a
        # restart can then no longer be verified.
        log.warning("ATTENDANZ_SESSION_SECRET_KEY not set: using a random key for this run")
        box = SecretBox(os.urandom(32))

    engine = engine or create_engine(str(settings.database_url), pool_pre_ping=True)
    session_factory = sessionmaker(bind=engine, expire_on_commit=False)
    app_clock = clock or SystemClock()
    # Request timings: counts and durations by route, saved in batches (ADR 0034).
    timings = RequestTimings(
        session_factory,
        flush_seconds=settings.stats_flush_seconds,
        keep_days=settings.stats_keep_days,
    )

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        timings.start()
        try:
            yield
        finally:
            timings.stop()  # saves what is left

    app = FastAPI(
        title="Attendanz API",
        version="0.1.0",
        lifespan=lifespan,
        # No interactive docs in production.
        docs_url=None if settings.env == "production" else "/docs",
        redoc_url=None,
        openapi_url=None if settings.env == "production" else "/openapi.json",
    )
    app.state.settings = settings
    app.state.clock = app_clock
    app.state.timings = timings
    # Added first, so it sits inside the timings: the waiting in line counts as response time.
    if settings.max_concurrent_requests > 0:
        app.add_middleware(ConcurrencyLimit, limit=settings.max_concurrent_requests)
    app.add_middleware(TimingMiddleware, timings=timings, clock=app_clock)
    app.state.mailer = mailer
    app.state.notifier = notifier
    if novac is None and settings.novac_secret_key.get_secret_value():
        novac = HttpNovac(
            settings.novac_base_url,
            settings.novac_public_key.get_secret_value(),
            settings.novac_secret_key.get_secret_value(),
        )
    app.state.novac = novac
    app.state.secretbox = box
    # Public keys trusted at the top of a key attestation chain; tests pass their own.
    app.state.attestation_roots = (
        attestation_roots if attestation_roots is not None else google_roots()
    )
    app.state.engine = engine
    app.state.session_factory = session_factory

    for module in (
        health,
        invite,
        download,
        code_page,
        auth,
        devices,
        classes,
        courses,
        timetable,
        sessions,
        checkins,
        register,
        reviews,
        photos,
        notifications,
        payments,
        privacy,
        demo,
        admin,
    ):
        app.include_router(module.router)
    return app


# `uvicorn attendanz.main:app` (create_engine does not connect until first use).
app = create_app()
