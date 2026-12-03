import base64
import os

import pytest
from fastapi.testclient import TestClient

from attendanz.config import Settings
from attendanz.mailer import MemoryMailer
from attendanz.main import create_app
from tests.conftest import make_settings


def _production() -> Settings:
    return Settings(
        _env_file=None,
        env="production",
        jwt_secret="x" * 40,
        session_secret_key=base64.b64encode(os.urandom(32)).decode(),
    )


def test_health_ok() -> None:
    client = TestClient(create_app(make_settings()))
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


def test_docs_hidden_in_production() -> None:
    client = TestClient(create_app(_production(), mailer=MemoryMailer()))
    assert client.get("/docs").status_code == 404
    assert client.get("/openapi.json").status_code == 404


def test_production_refuses_console_mailer() -> None:
    with pytest.raises(RuntimeError, match="email provider"):
        create_app(_production())
