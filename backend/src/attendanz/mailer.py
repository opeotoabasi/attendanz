"""Sends one-time sign-in codes (ADR 0002, ADR 0012).

Production sends through an SMTP relay (Brevo) or, where SMTP ports are blocked (Render's free
tier), through Brevo's HTTPS API. Development prints codes to the console.
Codes never reach log files. The email has a plain-text part and an HTML one in the app's
colours, with the logo sent inside the message so nothing is fetched from a server.
"""

import json
import logging
import smtplib
import ssl
import sys
import urllib.error
import urllib.request
from email.message import EmailMessage
from email.utils import make_msgid, parseaddr
from functools import cache
from html import escape
from importlib.resources import files
from typing import Protocol

log = logging.getLogger(__name__)


# The app's colours (android ui/Theme.kt). Email clients need them written on each element.
_PAGE, _SURFACE, _INK, _INK_SOFT = "#F0EFEA", "#FFFFFF", "#15151A", "#5E5E66"
_HAIRLINE, _SIGNAL, _TINT = "#DEDCD4", "#F05A22", "#FBE4D8"
_SANS = "'IBM Plex Sans', -apple-system, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif"
_TITLE = f"'Bricolage Grotesque', {_SANS}"
_MONO = "'IBM Plex Mono', 'Roboto Mono', Consolas, Menlo, monospace"


@cache
def _logo() -> bytes:
    """Drawn by scripts/email_logo.sh."""
    return files("attendanz").joinpath("email_logo.png").read_bytes()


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


def _code_html(code: str, minutes: int, logo_src: str, link: str) -> str:
    """Tables and inline styles only: that is what email clients keep."""
    code = escape(code)
    table = 'role="presentation" cellpadding="0" cellspacing="0" border="0"'
    button = (
        ""
        if not link
        else f"""
<table {table} style="margin:20px auto 0;">
<tr><td align="center" bgcolor="{_SIGNAL}" style="background-color:{_SIGNAL};border-radius:14px;">
<a href="{escape(link)}" style="display:inline-block;padding:14px 34px;font:bold 16px/20px \
{_SANS};color:{_INK};text-decoration:none;">Use this code</a>
</td></tr>
</table>
<p style="margin:10px 0 0;font:13px/20px {_SANS};color:{_INK_SOFT};">Copy it, or sign in on \
your phone.</p>"""
    )
    return f"""\
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light">
<title>Your Attendanz sign-in code</title>
</head>
<body style="margin:0;padding:0;background-color:{_PAGE};">
<table {table} width="100%" bgcolor="{_PAGE}" style="background-color:{_PAGE};">
<tr><td align="center" style="padding:32px 16px;">
<table {table} width="100%" style="max-width:440px;">
<tr><td align="center" bgcolor="{_INK}" \
style="background-color:{_INK};border-radius:20px 20px 0 0;padding:28px 24px;">
<img src="{escape(logo_src)}" width="206" height="44" alt="attendanz" \
style="display:block;border:0;color:{_PAGE};font:bold 26px {_TITLE};">
</td></tr>
<tr><td height="4" bgcolor="{_SIGNAL}" \
style="background-color:{_SIGNAL};font-size:0;line-height:4px;">&nbsp;</td></tr>
<tr><td align="center" bgcolor="{_SURFACE}" \
style="background-color:{_SURFACE};border-radius:0 0 20px 20px;padding:32px 24px;">
<h1 style="margin:0 0 8px;font:bold 24px/30px {_TITLE};color:{_INK};">Your sign-in code</h1>
<p style="margin:0 0 24px;font:15px/22px {_SANS};color:{_INK_SOFT};">Type it into the app \
to continue.</p>
<table {table}>
<tr><td align="center" bgcolor="{_TINT}" \
style="background-color:{_TINT};border-radius:14px;padding:16px 20px 16px 28px;">
<span style="font:bold 36px/44px {_MONO};letter-spacing:8px;color:{_INK};">{code}</span>
</td></tr>
</table>{button}
<p style="margin:24px 0 0;font:13px/20px {_MONO};color:{_INK_SOFT};">Works once, for \
{minutes} minutes.</p>
<p style="margin:24px 0 0;padding-top:20px;border-top:1px solid {_HAIRLINE};\
font:13px/20px {_SANS};color:{_INK_SOFT};">If you did not ask for it, ignore this email: \
nobody can sign in without the code.</p>
</td></tr>
<tr><td align="center" style="padding:20px 24px 0;font:12px/18px {_SANS};color:{_INK_SOFT};">
Attendanz &middot; Right place. Right person.</td></tr>
</table>
</td></tr>
</table>
</body>
</html>
"""


def code_message(
    sender: str, email: str, code: str, minutes: int, public_url: str = ""
) -> EmailMessage:
    msg = EmailMessage()
    msg["From"] = sender
    msg["To"] = email
    msg["Subject"] = "Your Attendanz sign-in code"
    domain = sender.rsplit("@", 1)[-1].strip("> ")
    msg["Message-ID"] = make_msgid(domain=domain)
    msg.set_content(
        f"Your Attendanz sign-in code is {code}\n\n"
        f"It works once, for {minutes} minutes. If you did not ask for it, ignore this "
        "email: nobody can sign in without the code.\n"
    )
    logo_cid = make_msgid(domain=domain)
    # After the "#" the code is not sent to our server, so it cannot reach a log there.
    link = f"{public_url.rstrip('/')}/code#{code}" if public_url else ""
    msg.add_alternative(_code_html(code, minutes, "cid:" + logo_cid[1:-1], link), subtype="html")
    themed = msg.get_body(preferencelist=("html",))
    assert themed is not None  # noqa: S101 - added on the line above
    themed.add_related(
        _logo(), "image", "png", cid=logo_cid, disposition="inline", filename="attendanz.png"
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
        public_url: str = "",
        timeout: float = 15.0,
    ) -> None:
        self.host, self.port = host, port
        self.username, self._password = username, password
        self.sender = sender
        self.code_minutes = code_minutes
        self.public_url = public_url
        self.timeout = timeout

    def send_code(self, email: str, code: str) -> None:
        msg = code_message(self.sender, email, code, self.code_minutes, self.public_url)
        try:
            with smtplib.SMTP(self.host, self.port, timeout=self.timeout) as smtp:
                smtp.starttls(context=ssl.create_default_context())
                smtp.login(self.username, self._password)
                smtp.send_message(msg)
        except (smtplib.SMTPException, OSError) as exc:
            # The exception text can quote the server's reply but never the message body.
            log.error("sign-in email not sent: %s", type(exc).__name__)
            raise MailerError("could not send the sign-in email") from exc


def _plain_text(minutes: int, code: str) -> str:
    return (
        f"Your Attendanz sign-in code is {code}\n\n"
        f"It works once, for {minutes} minutes. If you did not ask for it, ignore this "
        "email: nobody can sign in without the code.\n"
    )


class BrevoApiMailer:
    """Sends through Brevo's HTTPS API (POST /v3/smtp/email) for hosts that block SMTP ports.

    The logo is an image on our own server (an inline attachment is not offered by this
    call), so `public_url` is required. The API key goes only in a header.
    """

    URL = "https://api.brevo.com/v3/smtp/email"

    def __init__(
        self,
        api_key: str,
        sender: str,
        *,
        code_minutes: int,
        public_url: str,
        timeout: float = 15.0,
    ) -> None:
        self._api_key = api_key
        self.sender = sender
        self.code_minutes = code_minutes
        self.public_url = public_url.rstrip("/")
        self.timeout = timeout

    def _body(self, email: str, code: str) -> dict[str, object]:
        name, address = parseaddr(self.sender)
        sender: dict[str, str] = {"email": address}
        if name:
            sender["name"] = name
        link = f"{self.public_url}/code#{code}"
        logo = f"{self.public_url}/payments/logo.png"
        return {
            "sender": sender,
            "to": [{"email": email}],
            "subject": "Your Attendanz sign-in code",
            "htmlContent": _code_html(code, self.code_minutes, logo, link),
            "textContent": _plain_text(self.code_minutes, code),
        }

    def send_code(self, email: str, code: str) -> None:
        req = urllib.request.Request(  # noqa: S310 (a fixed https address)
            self.URL,
            data=json.dumps(self._body(email, code)).encode(),
            method="POST",
            headers={
                "api-key": self._api_key,
                "Content-Type": "application/json",
                "Accept": "application/json",
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout):  # noqa: S310
                pass
        except (urllib.error.URLError, OSError) as exc:
            # Only the kind of failure and the status are logged, never the body or the key.
            status = getattr(exc, "code", "")
            log.error("sign-in email not sent: %s %s", type(exc).__name__, status)
            raise MailerError("could not send the sign-in email") from exc
