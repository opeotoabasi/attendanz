"""The public privacy page (ADR 0038)."""

from fastapi.testclient import TestClient

from attendanz.main import create_app
from tests.conftest import make_settings


def _page(contact: str = "") -> tuple[str, dict[str, str]]:
    settings = make_settings().model_copy(update={"privacy_contact": contact})
    client = TestClient(create_app(settings))
    r = client.get("/privacy")
    assert r.status_code == 200
    return r.text, dict(r.headers)


def test_the_page_says_what_is_kept_for_how_long_and_who_else_handles_it() -> None:
    text, headers = _page()
    assert headers["content-type"].startswith("text/html")
    for fact in (
        "90 days",
        "7 days",
        "Brevo",
        "Render",
        "Neon",
        "Novac",
        "Germany",
        "France",
        "No software recognises faces",
        "We do not collect your location",
        "Data Protection Act 2023",
    ):
        assert fact in text, fact
    assert "__" not in text  # every placeholder was filled


def test_the_page_runs_no_script_and_loads_nothing() -> None:
    text, headers = _page()
    assert "<script" not in text
    csp = headers["content-security-policy"]
    assert (
        "default-src 'none'" in csp and "script-src" not in csp and "frame-ancestors 'none'" in csp
    )
    nonce = csp.split("style-src 'nonce-")[1].split("'")[0]
    assert f'<style nonce="{nonce}">' in text
    assert "http://" not in text and "https://" not in text  # no outside links or resources


def test_without_a_contact_it_points_to_the_class_rep() -> None:
    text, _ = _page()
    assert "tell your class rep" in text and "mailto:" not in text


def test_the_contact_is_shown_and_cannot_inject_markup() -> None:
    text, _ = _page('privacy@attendanz.test"><script>alert(1)</script>')
    assert "<script" not in text
    assert "mailto:privacy@attendanz.test&quot;&gt;&lt;script&gt;" in text
    text, _ = _page("privacy@attendanz.test")
    assert 'href="mailto:privacy@attendanz.test"' in text
