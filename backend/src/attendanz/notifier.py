"""Tells students' phones that a class is open, through Firebase Cloud Messaging (ADR 0022).

Google carries the message, so it holds only what a notice on the wall would: the course, and
when the session closes. Never a token, a secret, a name or a matric number.
"""

import json
import logging
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from threading import Lock
from typing import Protocol
from urllib.parse import urlencode

import jwt

log = logging.getLogger(__name__)

SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
TOKEN_URL = "https://oauth2.googleapis.com/token"  # noqa: S105 (an address, not a secret)
GRANT = "urn:ietf:params:oauth:grant-type:jwt-bearer"
TIMEOUT_SECONDS = 10
AT_ONCE = 16


@dataclass(frozen=True)
class SessionNotice:
    session_id: str
    course_code: str
    course_title: str
    closes_at_ms: int
    ttl_seconds: int  # not delivered after this: the session is over

    def data(self) -> dict[str, str]:
        return {
            "type": "session_open",
            "session_id": self.session_id,
            "course_code": self.course_code,
            "course_title": self.course_title,
            "closes_at_ms": str(self.closes_at_ms),
        }


class Notifier(Protocol):
    def send(self, tokens: list[str], notice: SessionNotice) -> list[str]:
        """Send to every phone. Returns the tokens that no longer exist, to be forgotten."""
        ...


class NoNotifier:
    """No Firebase project configured: nobody is notified."""

    def send(self, tokens: list[str], notice: SessionNotice) -> list[str]:
        return []


class MemoryNotifier:
    """Tests: keeps what was sent; tokens in `gone` act like uninstalled apps."""

    def __init__(self) -> None:
        self.sent: list[tuple[list[str], SessionNotice]] = []
        self.gone: set[str] = set()

    def send(self, tokens: list[str], notice: SessionNotice) -> list[str]:
        self.sent.append((sorted(tokens), notice))
        return [t for t in tokens if t in self.gone]


class FcmNotifier:
    """Firebase's HTTP v1 API, signed in with a service account key file."""

    def __init__(self, credentials: Path) -> None:
        raw = json.loads(credentials.read_text())
        self._email: str = raw["client_email"]
        self._key: str = raw["private_key"]
        self._url = f"https://fcm.googleapis.com/v1/projects/{raw['project_id']}/messages:send"
        self._access = ""
        self._access_until = 0.0
        self._lock = Lock()

    def _post(self, url: str, body: bytes, headers: dict[str, str]) -> bytes:
        request = urllib.request.Request(url, data=body, headers=headers)  # noqa: S310 (https)
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as r:  # noqa: S310
            data: bytes = r.read()
            return data

    def _access_token(self) -> str:
        with self._lock:
            now = time.time()
            if now < self._access_until - 60:
                return self._access
            claims = {
                "iss": self._email,
                "scope": SCOPE,
                "aud": TOKEN_URL,
                "iat": int(now),
                "exp": int(now) + 3600,
            }
            signed = jwt.encode(claims, self._key, algorithm="RS256")
            form = urlencode({"grant_type": GRANT, "assertion": signed})
            reply = json.loads(
                self._post(
                    TOKEN_URL,
                    form.encode(),
                    {"Content-Type": "application/x-www-form-urlencoded"},
                )
            )
            self._access = reply["access_token"]
            self._access_until = now + int(reply["expires_in"])
            return self._access

    def send(self, tokens: list[str], notice: SessionNotice) -> list[str]:
        if not tokens:
            return []
        try:
            access = self._access_token()
        except (OSError, KeyError, ValueError) as exc:
            log.warning("notifications: could not sign in to Firebase (%s)", type(exc).__name__)
            return []
        with ThreadPoolExecutor(AT_ONCE) as pool:
            alive = list(pool.map(lambda t: self._send_one(access, t, notice), tokens))
        return [t for t, ok in zip(tokens, alive, strict=True) if not ok]

    def _send_one(self, access: str, token: str, notice: SessionNotice) -> bool:
        """False only if Firebase says the app is gone from that phone."""
        message = {
            "message": {
                "fid": token,  # the app's Firebase installation id
                "data": notice.data(),
                "android": {"priority": "HIGH", "ttl": f"{notice.ttl_seconds}s"},
            }
        }
        try:
            self._post(
                self._url,
                json.dumps(message).encode(),
                {"Authorization": f"Bearer {access}", "Content-Type": "application/json"},
            )
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                return False
            log.warning("notifications: Firebase refused one (%d)", exc.code)
        except OSError as exc:
            log.warning("notifications: one was not sent (%s)", type(exc).__name__)
        return True
