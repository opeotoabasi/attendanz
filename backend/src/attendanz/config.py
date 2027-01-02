"""Application settings, loaded from environment variables (and .env in development).

Secrets are typed as SecretStr so they never appear in reprs or logs.
"""

import base64
import binascii
from functools import lru_cache
from pathlib import Path
from typing import Annotated, Literal, Self

from pydantic import Field, PostgresDsn, SecretStr, field_validator, model_validator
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
    # Or an https address to send the download to (a GitHub release): hosts with no lasting
    # disk cannot keep the file. Takes the place of app_download_file when set.
    app_download_url: str = ""
    # This server's own https address, for the button in the sign-in email (ADR 0029). Empty:
    # the email has no button.
    public_url: str = ""
    # Where the public privacy page says to write with questions or to ask for deletion (ADR 0038).
    # Empty: the page tells people to ask their class rep.
    privacy_contact: str = ""
    # The Android app the sign-in page opens: the pilot build's id until there is a release.
    # The demo class for people with no school email (ADR 0031).
    demo_enabled: bool = True
    app_package: str = Field("ng.com.attendanz.app.debug", pattern=r"^[A-Za-z0-9_.]+$")
    # Staff recognition is left out for now (2026-12-05): empty means no staff accounts.
    staff_email_domains: Annotated[list[str], NoDecode] = []

    # --- Email (ADR 0012): an SMTP relay such as Brevo. Unset = console mailer (not in
    # production). The password is the provider's SMTP key, never an account password.
    smtp_host: str = ""
    smtp_port: int = 587
    smtp_username: str = ""
    smtp_password: SecretStr = SecretStr("")
    # Brevo's HTTPS API, for hosts that block SMTP ports (Render's free tier). Used instead of
    # SMTP when set. Needs public_url (the email's logo is fetched from there) and mail_from.
    brevo_api_key: SecretStr = SecretStr("")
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

    # --- Statistics (ADR 0034): counts and timings only, never a person --------------------------
    stats_flush_seconds: int = 30  # how often buffered request timings are saved; 0: only on stop
    stats_keep_days: int = 30  # per-minute request timings older than this are deleted

    # --- Admission control (ADR 0036): requests worked on at once; the rest wait in line.
    # Keep it below the database pool (15) so every admitted request finds a connection. 0: off.
    max_concurrent_requests: int = 10

    # --- The admin stats screen (ADR 0035). Off unless both are set: the hash comes from
    # scripts/admin_password.py and lives only in the host's settings, never in the repo.
    admin_emails: Annotated[list[str], NoDecode] = []  # accounts that may ask at all
    admin_password_hash: SecretStr = SecretStr("")
    admin_pass_minutes: int = 15  # how long a correct password opens the screen
    admin_max_failures: int = 5  # wrong passwords allowed inside the lockout window
    admin_lockout_minutes: int = 30

    @field_validator("database_url", mode="before")
    @classmethod
    def _database_driver(cls, value: object) -> object:
        # Hosts hand out "postgres://" or "postgresql://" addresses; the driver we use is
        # psycopg 3, which SQLAlchemy names "postgresql+psycopg".
        if isinstance(value, str):
            for prefix in ("postgres://", "postgresql://"):
                if value.startswith(prefix):
                    return "postgresql+psycopg://" + value[len(prefix) :]
        return value

    @model_validator(mode="before")
    @classmethod
    def _split_domains(cls, data: object) -> object:
        if isinstance(data, dict):
            raw = data.get("staff_email_domains")
            if isinstance(raw, str):
                data["staff_email_domains"] = [d.strip().lower() for d in raw.split(",") if d]
            admins = data.get("admin_emails")
            if isinstance(admins, str):
                data["admin_emails"] = [a.strip().lower() for a in admins.split(",") if a.strip()]
            elif isinstance(admins, list):
                data["admin_emails"] = [str(a).strip().lower() for a in admins if str(a).strip()]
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
        if self.app_download_url and not self.app_download_url.startswith("https://"):
            raise ValueError("app_download_url must start with https://")
        if self.brevo_api_key.get_secret_value() and not (self.mail_from and self.public_url):
            raise ValueError("brevo_api_key needs mail_from and public_url")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
