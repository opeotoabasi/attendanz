"""Application settings, loaded from environment variables (and .env in development).

Secrets are typed as SecretStr so they never appear in reprs or logs.
"""

from functools import lru_cache
from typing import Literal

from pydantic import Field, PostgresDsn, SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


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
    jwt_secret: SecretStr = SecretStr("dev-only-change-me")
    # Encrypts session secrets at rest. 32 bytes, base64-encoded.
    session_secret_key: SecretStr = SecretStr("")


@lru_cache
def get_settings() -> Settings:
    return Settings()
