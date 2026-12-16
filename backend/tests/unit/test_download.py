"""The page the app is downloaded from."""

from pathlib import Path

from fastapi.testclient import TestClient

from attendanz.main import create_app
from tests.conftest import make_settings


def _client(apk: Path | None) -> TestClient:
    settings = make_settings().model_copy(
        update={"app_download_file": apk, "public_url": "https://api.example.test"}
    )
    return TestClient(create_app(settings))


def test_page_and_file(tmp_path: Path) -> None:
    apk = tmp_path / "attendanz.apk"
    apk.write_bytes(b"PK first build")
    client = _client(apk)
    page = client.get("/download")
    assert page.status_code == 200
    assert 'href="/download/attendanz.apk"' in page.text and "<svg" in page.text
    r = client.get("/download/attendanz.apk")
    assert r.content == b"PK first build"
    assert r.headers["content-type"] == "application/vnd.android.package-archive"
    assert r.headers["cache-control"] == "no-store"
    apk.write_bytes(b"PK second build")  # a new build replaces the file, no restart
    assert client.get("/download/attendanz.apk").content == b"PK second build"


def test_no_file(tmp_path: Path) -> None:
    client = _client(tmp_path / "missing.apk")
    assert "not available" in client.get("/download").text
    assert client.get("/download/attendanz.apk").status_code == 404


def test_redirect_to_a_release_page(tmp_path: Path) -> None:
    release = "https://github.com/example/app/releases/latest/download/attendanz.apk"
    settings = make_settings().model_copy(
        update={"app_download_url": release, "public_url": "https://api.example.test"}
    )
    client = TestClient(create_app(settings))
    page = client.get("/download")
    assert 'href="/download/attendanz.apk"' in page.text and "not available" not in page.text
    r = client.get("/download/attendanz.apk", follow_redirects=False)
    assert r.status_code == 302 and r.headers["location"] == release
