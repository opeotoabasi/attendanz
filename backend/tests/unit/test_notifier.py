"""The Firebase sender, with Google's side played by the test."""

import io
import json
import urllib.error
from email.message import Message
from pathlib import Path
from urllib.parse import parse_qs

import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa

from attendanz.notifier import TOKEN_URL, FcmNotifier, SessionNotice

NOTICE = SessionNotice("s-1", "EEE101", "Circuits", 1_764_752_415_000, 300)
KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


class Google(FcmNotifier):
    """Records each request; `errors` maps a phone's id to the status Firebase gives."""

    def __init__(self, credentials: Path) -> None:
        super().__init__(credentials)
        self.requests: list[tuple[str, bytes, dict[str, str]]] = []
        self.errors: dict[str, int] = {}
        self.down = False

    def _post(self, url: str, body: bytes, headers: dict[str, str]) -> bytes:
        self.requests.append((url, body, headers))
        if self.down:
            raise urllib.error.URLError("no route")
        if url == TOKEN_URL:
            return b'{"access_token": "ya29.test", "expires_in": 3599}'
        code = self.errors.get(json.loads(body)["message"]["fid"])
        if code is not None:
            raise urllib.error.HTTPError(url, code, "", Message(), io.BytesIO())
        return b"{}"


@pytest.fixture
def google(tmp_path: Path) -> Google:
    pem = KEY.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode()
    f = tmp_path / "key.json"
    f.write_text(
        json.dumps({"project_id": "demo", "client_email": "a@demo.example", "private_key": pem})
    )
    return Google(f)


def test_signs_in_once_and_sends_only_the_notice(google: Google) -> None:
    assert google.send(["phone-1"], NOTICE) == []
    assert google.send(["phone-1"], NOTICE) == []
    sign_in, *sends = google.requests
    claims = jwt.decode(
        parse_qs(sign_in[1].decode())["assertion"][0],
        KEY.public_key(),
        algorithms=["RS256"],
        audience=TOKEN_URL,
    )
    assert claims["iss"] == "a@demo.example"
    assert len(sends) == 2  # the second time needed no new sign-in
    url, body, headers = sends[0]
    assert url == "https://fcm.googleapis.com/v1/projects/demo/messages:send"
    assert headers["Authorization"] == "Bearer ya29.test"
    assert json.loads(body) == {
        "message": {
            "fid": "phone-1",
            "data": NOTICE.data(),
            "android": {"priority": "HIGH", "ttl": "300s"},
        }
    }


def test_only_phones_without_the_app_are_forgotten(google: Google) -> None:
    google.errors = {"gone": 404, "busy": 503}
    assert google.send(["ok", "gone", "busy"], NOTICE) == ["gone"]


def test_no_internet_is_not_a_failure(google: Google) -> None:
    google.down = True
    assert google.send(["phone-1"], NOTICE) == []
