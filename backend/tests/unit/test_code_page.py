"""The page behind the email's button (ADR 0029)."""

from fastapi.testclient import TestClient

from attendanz.main import create_app
from tests.conftest import make_settings


def test_code_page_runs_only_its_own_script_and_is_not_cached() -> None:
    client = TestClient(create_app(make_settings()))
    first, second = client.get("/code"), client.get("/code")
    assert first.status_code == 200
    csp = first.headers["content-security-policy"]
    nonce = csp.split("script-src 'nonce-")[1].split("'")[0]
    assert f'<script nonce="{nonce}">' in first.text
    assert csp != second.headers["content-security-policy"]  # a new nonce each time
    assert first.headers["cache-control"] == "no-store"
    # Only the installed app may take the code, never another app that claims the scheme.
    assert "package=ng.com.attendanz.app.debug;end" in first.text
    assert "__" not in first.text
