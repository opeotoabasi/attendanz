"""Sends one-time sign-in codes. Behind an interface until an email provider is chosen."""

import sys
from typing import Protocol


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
