"""Sends one-time sign-in codes (ADR 0002, ADR 0012).

Production sends through an SMTP relay (Brevo). Development prints codes to the console.
Codes never reach log files.
"""

import logging
import smtplib
import ssl
import sys
from email.message import EmailMessage
from email.utils import make_msgid
from typing import Protocol

log = logging.getLogger(__name__)


class MailerError(Exception):
    """The code could not be handed to the email provider."""


class Mailer(Protocol):
    def send_code(self, email: str, code: str) -> None: ...


class ConsoleMailer:
    """Development only: writes the code to stdout so you can sign in locally.

    Deliberately bypasses the logger: codes must never reach log files.
    """

    def send_code(self, email: str, code: str) -> None:
        sys.stdout.write(f"[dev mailer] sign-in code for {email}: {code}\n")
        sys.stdout.flush()


class MemoryMailer:
    """Tests: keeps the last code sent to each address."""

    def __init__(self) -> None:
        self.sent: dict[str, str] = {}

    def send_code(self, email: str, code: str) -> None:
        self.sent[email] = code


def code_message(sender: str, email: str, code: str, minutes: int) -> EmailMessage:
    msg = EmailMessage()
    msg["From"] = sender
    msg["To"] = email
    msg["Subject"] = "Your Attendanz sign-in code"
    msg["Message-ID"] = make_msgid(domain=sender.rsplit("@", 1)[-1].strip("> "))
    msg.set_content(
        f"Your Attendanz sign-in code is {code}\n\n"
        f"It works once, for {minutes} minutes. If you did not ask for it, ignore this "
        "email: nobody can sign in without the code.\n"
    )
    return msg


class SmtpMailer:
    """Sends through an SMTP relay with STARTTLS and a login (Brevo: smtp-relay.brevo.com:587).

    The connection must be encrypted: if the server does not offer STARTTLS, nothing is sent.
    """

    def __init__(
        self,
        host: str,
        port: int,
        username: str,
        password: str,
        sender: str,
        *,
        code_minutes: int,
        timeout: float = 15.0,
    ) -> None:
        self.host, self.port = host, port
        self.username, self._password = username, password
        self.sender = sender
        self.code_minutes = code_minutes
        self.timeout = timeout

    def send_code(self, email: str, code: str) -> None:
        msg = code_message(self.sender, email, code, self.code_minutes)
        try:
            with smtplib.SMTP(self.host, self.port, timeout=self.timeout) as smtp:
                smtp.starttls(context=ssl.create_default_context())
                smtp.login(self.username, self._password)
                smtp.send_message(msg)
        except (smtplib.SMTPException, OSError) as exc:
            # The exception text can quote the server's reply but never the message body.
            log.error("sign-in email not sent: %s", type(exc).__name__)
            raise MailerError("could not send the sign-in email") from exc
