import logging

import pytest

from attendanz.config import Settings
from attendanz.logging import REDACTED, RedactingFilter, redact


@pytest.mark.parametrize(
    "line",
    [
        "token=abc123def",
        "session_secret: s3cr3t",
        '{"signature": "MEUCIQDx"}',
        "nonce=8f2a",
        "Authorization: Bearer eyJhbGciOi.payload.sig",
        "otp_code=482913",
    ],
)
def test_redact_hides_sensitive_values(line: str) -> None:
    out = redact(line)
    assert REDACTED in out
    for secret in ("abc123def", "s3cr3t", "MEUCIQDx", "8f2a", "eyJhbGciOi", "482913"):
        assert secret not in out


def test_redact_keeps_harmless_text() -> None:
    assert redact("session started course=CSC401 tier=lecture") == (
        "session started course=CSC401 tier=lecture"
    )


def test_filter_redacts_args(caplog: pytest.LogCaptureFixture) -> None:
    logger = logging.getLogger("test.redact")
    logger.addFilter(RedactingFilter())
    with caplog.at_level(logging.INFO, logger="test.redact"):
        logger.info("payload %s", {"token": "abc123def", "window": 7})
    assert "abc123def" not in caplog.text
    assert "window" in caplog.text


def test_settings_secrets_not_in_repr() -> None:
    s = Settings(jwt_secret="very-secret-value")
    assert "very-secret-value" not in repr(s)
