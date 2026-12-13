"""The SMTP mailer (ADR 0012), against a fake SMTP server: no real email is sent."""

import logging
import smtplib
import ssl
from email.message import EmailMessage
from typing import Any, ClassVar

import pytest
from pydantic import SecretStr, ValidationError

from attendanz.config import Settings
from attendanz.mailer import MailerError, SmtpMailer, code_message
from attendanz.main import create_app
from tests.conftest import make_settings


class FakeSmtp:
    instances: ClassVar[list["FakeSmtp"]] = []
    fail_at: ClassVar[str | None] = None

    def __init__(self, host: str, port: int, timeout: float) -> None:
        self.host, self.port, self.timeout = host, port, timeout
        self.calls: list[str] = []
        self.sent: list[EmailMessage] = []
        FakeSmtp.instances.append(self)

    def __enter__(self) -> "FakeSmtp":
        return self

    def __exit__(self, *exc: Any) -> None:
        self.calls.append("quit")

    def _step(self, name: str) -> None:
        self.calls.append(name)
        if FakeSmtp.fail_at == name:
            raise smtplib.SMTPAuthenticationError(535, b"bad key")

    def starttls(self, context: ssl.SSLContext) -> None:
        assert context.verify_mode == ssl.CERT_REQUIRED
        self._step("starttls")

    def login(self, user: str, password: str) -> None:
        assert (user, password) == ("relay-user", "smtp-key")
        self._step("login")

    def send_message(self, msg: EmailMessage) -> None:
        self._step("send")
        self.sent.append(msg)


@pytest.fixture
def fake_smtp(monkeypatch: pytest.MonkeyPatch) -> type[FakeSmtp]:
    FakeSmtp.instances = []
    FakeSmtp.fail_at = None
    monkeypatch.setattr(smtplib, "SMTP", FakeSmtp)
    return FakeSmtp


def _mailer() -> SmtpMailer:
    return SmtpMailer(
        "smtp-relay.brevo.com",
        587,
        "relay-user",
        "smtp-key",
        "Attendanz <no-reply@attendanz.example>",
        code_minutes=10,
    )


def test_sends_over_tls_after_login(fake_smtp: type[FakeSmtp]) -> None:
    _mailer().send_code("o.okon.eeg2025045@student.oauife.edu.ng", "123456")
    (smtp,) = fake_smtp.instances
    assert (smtp.host, smtp.port) == ("smtp-relay.brevo.com", 587)
    assert smtp.calls == ["starttls", "login", "send", "quit"]
    (msg,) = smtp.sent
    assert msg["To"] == "o.okon.eeg2025045@student.oauife.edu.ng"
    assert msg["From"] == "Attendanz <no-reply@attendanz.example>"
    plain = _part(msg, "plain")
    assert "123456" in plain
    assert "123456" not in msg["Subject"]  # lock-screen previews often show the subject
    assert "10 minutes" in plain
    assert msg["Message-ID"].endswith("@attendanz.example>")


def _part(msg: EmailMessage, kind: str) -> str:
    body = msg.get_body(preferencelist=(kind,))
    assert body is not None
    return str(body.get_content())


def test_themed_email_carries_its_own_logo() -> None:
    msg = code_message("Attendanz <no-reply@attendanz.example>", "a@b.example", "123456", 10)
    html = _part(msg, "html")
    assert "123456" in html
    assert "10 minutes" in html
    (logo,) = [p for p in msg.walk() if p.get_content_type() == "image/png"]
    assert logo.get_content().startswith(b"\x89PNG")
    assert f'src="cid:{logo["Content-ID"][1:-1]}"' in html
    assert "http" not in html  # no server address set: nothing is fetched or linked


def test_button_carries_the_code_where_our_server_never_sees_it() -> None:
    msg = code_message("a@b.example", "c@d.example", "123456", 10, "https://api.example.test/")
    html = _part(msg, "html")
    assert html.count("http") == 1  # the button, and nothing fetched
    assert 'href="https://api.example.test/code#123456"' in html


@pytest.mark.parametrize("step", ["starttls", "login", "send"])
def test_failure_raises_without_leaking_the_code(
    fake_smtp: type[FakeSmtp], step: str, caplog: pytest.LogCaptureFixture
) -> None:
    fake_smtp.fail_at = step
    with caplog.at_level(logging.DEBUG), pytest.raises(MailerError):
        _mailer().send_code("o.okon.eeg2025045@student.oauife.edu.ng", "654321")
    assert "654321" not in caplog.text
    assert "smtp-key" not in caplog.text
    if step != "send":
        assert fake_smtp.instances[0].sent == []  # nothing sent before TLS and login


def test_unreachable_server_is_a_mailer_error(monkeypatch: pytest.MonkeyPatch) -> None:
    def refuse(*args: Any, **kwargs: Any) -> None:
        raise ConnectionRefusedError

    monkeypatch.setattr(smtplib, "SMTP", refuse)
    with pytest.raises(MailerError):
        _mailer().send_code("o.okon.eeg2025045@student.oauife.edu.ng", "123456")


def test_smtp_settings_must_be_complete() -> None:
    with pytest.raises(ValidationError, match="smtp_host needs"):
        Settings(_env_file=None, smtp_host="smtp-relay.brevo.com", smtp_username="u")


def test_app_uses_smtp_when_configured() -> None:
    settings = make_settings().model_copy(
        update={
            "smtp_host": "smtp-relay.brevo.com",
            "smtp_username": "relay-user",
            "smtp_password": SecretStr("smtp-key"),
            "mail_from": "Attendanz <no-reply@attendanz.example>",
        }
    )
    app = create_app(settings)
    assert isinstance(app.state.mailer, SmtpMailer)


def test_production_without_email_provider_refuses_to_start() -> None:
    settings = make_settings().model_copy(update={"env": "production"})
    with pytest.raises(RuntimeError, match="no email provider"):
        create_app(settings)
