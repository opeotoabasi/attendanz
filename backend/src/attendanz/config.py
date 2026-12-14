"""Application settings, loaded from environment variables (and .env in development).

Secrets are typed as SecretStr so they never appear in reprs or logs.
"""

import base64
import binascii
from functools import lru_cache
from pathlib import Path
from typing import Annotated, Literal, Self

from pydantic import Field, PostgresDsn, SecretStr, model_validator
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict

DEV_JWT_SECRET = "dev-only-change-me"  # noqa: S105 (placeholder, rejected in production)


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="ATTENDANZ_",
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    env: Literal["development", "test", "production"] = "development"
    log_level: str = "INFO"

    database_url: PostgresDsn = Field(
        default=PostgresDsn("postgresql+psycopg://attendanz@localhost:5432/attendanz_dev"),
    )

    # Signs access tokens (JWT). Must be long and random in production.
    jwt_secret: SecretStr = SecretStr(DEV_JWT_SECRET)
    access_token_minutes: int = 15
    refresh_token_days: int = 30
    # A swapped refresh token still works this long if its replacement was never used: on a
    # weak network the phone may not have received the reply.
    refresh_reuse_grace_seconds: int = 60

    # Encrypts session secrets at rest. 32 bytes, base64-encoded. Empty means "generate a
    # random key at startup", which is only allowed outside production (secrets then do not
    # survive a restart).
    session_secret_key: SecretStr = SecretStr("")

    # --- Identity (ADR 0002) -------------------------------------------------------------
    # OAU student emails: <anything>.eeg2025045@student.oauife.edu.ng -> EEG/2025/045.
    # Matched case-insensitively against the whole email. The pattern needs either a named
    # group "matric" or the groups `matric_format` uses; an optional group "name" gives the
    # suggested display name.
    student_email_pattern: str = (
        r"^(?P<name>[a-z0-9._-]*?)[._-]?(?P<dept>[a-z]{3})(?P<year>\d{4})(?P<serial>\d{3,5})"
        r"@student\.oauife\.edu\.ng$"
    )
    matric_format: str = "{dept}/{year}/{serial}"
    # The Android app file offered on a class's invite page (ADR 0028). Unset: no download.
    app_download_file: Path | None = None
    # This server's own https address, for the button in the sign-in email (ADR 0029). Empty:
    # the email has no button.
    public_url: str = ""
    # The Android app the sign-in page opens: the pilot build's id until there is a release.
    # The demo class for people with no school email (ADR 0031).
    demo_enabled: bool = True
    app_package: str = Field("dev.attendanz.app.debug", pattern=r"^[A-Za-z0-9_.]+$")
    # Staff recognition is left out for now (2026-12-05): empty means no staff accounts.
    staff_email_domains: Annotated[list[str], NoDecode] = []

    # --- Email (ADR 0012): an SMTP relay such as Brevo. Unset = console mailer (not in
    # production). The password is the provider's SMTP key, never an account password.
    smtp_host: str = ""
    smtp_port: int = 587
    smtp_username: str = ""
    smtp_password: SecretStr = SecretStr("")
    # e.g. "Attendanz <no-reply@your-domain>": a sender verified at the provider.
    mail_from: str = ""

    # --- Payments (ADR 0030): Novac. Unset keys: nobody can pay, and the free period still
    # ends. Test keys (nc_test...) only accept test payments, live keys only real ones.
    novac_public_key: SecretStr = SecretStr("")
    novac_secret_key: SecretStr = SecretStr("")
    novac_base_url: str = "https://api.novacpayment.com"
    # Novac sends its payment notices from here (its webhook page); anything else is refused.
    novac_webhook_ips: Annotated[list[str], NoDecode] = ["18.233.137.110"]

    # --- One-time codes --------------------------------------------------------------------
    otp_minutes: int = 10
    otp_max_attempts: int = 5
    otp_max_per_15_minutes: int = 5
    # Changes whenever the consent text changes; people agree again (ADR 0019).
    # 2026-12-photos: an enrolment photo and, for some check-ins, a selfie (ADR 0020).
    consent_policy_version: str = "2026-12-photos"

    # --- Sessions and check-ins ------------------------------------------------------------
    session_max_hours: int = 4
    offline_grace_hours: int = 24  # ADR 0008
    checkin_metadata_days: int = 90  # ADR 0007
    checkin_batch_max: int = 50

    # --- Notifications (ADR 0022) --------------------------------------------------------------
    # A Firebase service account key file (JSON). Empty: nobody is notified. Never commit it.
    fcm_credentials_file: str = ""

    # --- Printed registers (PDF) ---------------------------------------------------------------
    school_name: str = "Obafemi Awolowo University"
    selfie_days: int = 7  # a selfie nobody reviews is deleted after this (ADR 0020)

    @model_validator(mode="before")
    @classmethod
    def _split_domains(cls, data: object) -> object:
        if isinstance(data, dict):
            raw = data.get("staff_email_domains")
            if isinstance(raw, str):
                data["staff_email_domains"] = [d.strip().lower() for d in raw.split(",") if d]
            ips = data.get("novac_webhook_ips")
            if isinstance(ips, str):
                data["novac_webhook_ips"] = [i.strip() for i in ips.split(",") if i.strip()]
        return data

    @model_validator(mode="after")
    def _check_secrets(self) -> Self:
        key = self.session_secret_key.get_secret_value()
        if key:
            try:
                if len(base64.b64decode(key, validate=True)) != 32:
                    raise ValueError
            except (binascii.Error, ValueError):
                raise ValueError("session_secret_key must be 32 bytes, base64-encoded") from None
        if self.env == "production":
            if self.jwt_secret.get_secret_value() == DEV_JWT_SECRET:
                raise ValueError("jwt_secret must be set in production")
            if len(self.jwt_secret.get_secret_value()) < 32:
                raise ValueError("jwt_secret must be at least 32 characters in production")
            if not key:
                raise ValueError("session_secret_key must be set in production")
        if self.public_url and not self.public_url.startswith("https://"):
            raise ValueError("public_url must start with https://")
        if self.smtp_host and not (
            self.smtp_username and self.smtp_password.get_secret_value() and self.mail_from
        ):
            raise ValueError("smtp_host needs smtp_username, smtp_password and mail_from")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
