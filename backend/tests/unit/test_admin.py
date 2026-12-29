"""The admin password hash and the admin pass token (ADR 0035)."""

from datetime import UTC, datetime, timedelta

import pytest

from attendanz import admin
from attendanz.auth.tokens import (
    InvalidAccessToken,
    decode_access_token,
    decode_admin_pass,
    issue_access_token,
    issue_admin_pass,
)
from attendanz.models import User, UserRole
from tests.conftest import make_settings

NOW = datetime(2026, 12, 30, 9, 0, tzinfo=UTC)
PASSWORD = "correct horse battery staple"  # a made-up one for tests only


def test_a_password_checks_against_its_own_hash_and_no_other() -> None:
    stored = admin.hash_password(PASSWORD)
    assert admin.verify_password(PASSWORD, stored)
    assert not admin.verify_password(PASSWORD + "x", stored)
    assert not admin.verify_password("", stored)


def test_the_hash_does_not_contain_the_password_and_is_salted() -> None:
    first, second = admin.hash_password(PASSWORD), admin.hash_password(PASSWORD)
    assert PASSWORD not in first
    assert first != second  # a new random salt each time
    assert admin.verify_password(PASSWORD, first) and admin.verify_password(PASSWORD, second)


def test_the_settings_inside_a_hash_are_used_when_checking() -> None:
    # A hash made with a cheaper setting still verifies, so the cost can change later.
    salt = bytes(range(16))
    key = admin._scrypt(PASSWORD, salt, 2**10, 8, 1)
    stored = f"scrypt$1024$8$1${admin._b64(salt)}${admin._b64(key)}"
    assert admin.verify_password(PASSWORD, stored)
    assert not admin.verify_password("nope", stored)


@pytest.mark.parametrize(
    "stored",
    [
        "",
        "plain",
        "scrypt$x$8$1$AAAA$AAAA",
        "bcrypt$1$2$3$AAAA$AAAA",
        "scrypt$16384$8$1$!!$!!",
        "a$b",
    ],
)
def test_a_value_that_is_not_one_of_our_hashes_never_verifies(stored: str) -> None:
    assert not admin.verify_password(PASSWORD, stored)


def _user() -> User:
    user = User(email="owner@example.test", role=UserRole.STUDENT)
    user.id = __import__("uuid").uuid4()
    return user


def test_an_admin_pass_works_for_its_minutes_and_not_after() -> None:
    settings = make_settings()
    user = _user()
    token = issue_admin_pass(user, settings, NOW)
    assert decode_admin_pass(token, settings, NOW + timedelta(minutes=14)) == str(user.id)
    with pytest.raises(InvalidAccessToken):
        decode_admin_pass(token, settings, NOW + timedelta(minutes=15, seconds=1))


def test_an_admin_pass_is_not_a_sign_in_and_a_sign_in_is_not_an_admin_pass() -> None:
    settings = make_settings()
    user = _user()
    with pytest.raises(InvalidAccessToken):
        decode_access_token(issue_admin_pass(user, settings, NOW), settings, NOW)
    with pytest.raises(InvalidAccessToken):
        decode_admin_pass(issue_access_token(user, settings, NOW), settings, NOW)


def test_an_admin_pass_signed_with_another_secret_is_refused() -> None:
    settings = make_settings()
    other = make_settings()
    other.jwt_secret = type(settings.jwt_secret)("another-secret-that-is-long-enough-1234")
    token = issue_admin_pass(_user(), other, NOW)
    with pytest.raises(InvalidAccessToken):
        decode_admin_pass(token, settings, NOW)


def test_admin_emails_are_read_from_a_comma_list_in_lower_case() -> None:
    settings = make_settings()
    parsed = type(settings)(
        _env_file=None,
        env="test",
        jwt_secret="test-jwt-secret-that-is-long-enough-123",
        session_secret_key=settings.session_secret_key,
        admin_emails=" A@Example.test, b@example.test ,",
    )
    assert parsed.admin_emails == ["a@example.test", "b@example.test"]
