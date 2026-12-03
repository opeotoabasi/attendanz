from fastapi.testclient import TestClient

from attendanz.config import Settings
from attendanz.main import create_app


def test_health_ok() -> None:
    client = TestClient(create_app(Settings(env="test")))
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


def test_docs_hidden_in_production() -> None:
    client = TestClient(create_app(Settings(env="production")))
    assert client.get("/docs").status_code == 404
    assert client.get("/openapi.json").status_code == 404
