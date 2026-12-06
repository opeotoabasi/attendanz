from datetime import timedelta

from sqlalchemy import select
from sqlalchemy.orm import Session

from attendanz.models import User
from tests.integration.conftest import LECTURER, STUDENT, Api


def _request(api: Api, email: str) -> int:
    return api.client.post("/auth/request-code", json={"email": email}).status_code


def _verify(api: Api, email: str, code: str, consent: bool = True) -> tuple[int, dict]:  # type: ignore[type-arg]
    r = api.client.post(
        "/auth/verify-code", json={"email": email, "code": code, "consent": consent}
    )
    return r.status_code, r.json()


def test_student_signs_in_and_matric_comes_from_email(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=headers).json()
    assert me["role"] == "student"
    assert me["matric_no"] == "CSC/2021/045"
    assert me["email"] == STUDENT


def test_name_suggested_from_email_and_changeable(api: Api) -> None:
    headers = api.sign_in(STUDENT)  # a.bello.csc2021045@...
    assert api.client.get("/auth/me", headers=headers).json()["name"] == "Bello"

    r = api.client.patch("/auth/me", json={"name": "  Adaeze   Bello "}, headers=headers)
    assert r.status_code == 200
    assert r.json()["name"] == "Adaeze Bello"
    # Signing in again keeps the chosen name.
    again = api.sign_in(STUDENT)
    assert api.client.get("/auth/me", headers=again).json()["name"] == "Adaeze Bello"

    for bad in ("", "   ", "x" * 101):
        assert api.client.patch("/auth/me", json={"name": bad}, headers=headers).status_code == 422
    assert api.client.patch("/auth/me", json={"name": "X"}).status_code == 401


def test_staff_signs_in_as_staff(api: Api) -> None:
    me = api.client.get("/auth/me", headers=api.sign_in(LECTURER)).json()
    assert me["role"] == "staff"
    assert me["matric_no"] is None


def test_non_school_email_refused(api: Api) -> None:
    assert _request(api, "someone@gmail.com") == 400


def test_consent_required_on_first_sign_in(api: Api) -> None:
    assert _request(api, STUDENT) == 202
    code = api.mailer.sent[STUDENT]
    status, body = _verify(api, STUDENT, code, consent=False)
    assert status == 428
    assert body["detail"]["error"] == "consent_required"
    # The code was not used up: the app asks for consent and retries.
    status, _ = _verify(api, STUDENT, code, consent=True)
    assert status == 200
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == STUDENT))
        assert user is not None
        assert user.consent_at == api.clock.now()
        assert user.consent_version == api.settings.consent_policy_version


def test_wrong_code_then_lockout(api: Api) -> None:
    _request(api, STUDENT)
    good = api.mailer.sent[STUDENT]
    bad = "000000" if good != "000000" else "111111"
    for _ in range(api.settings.otp_max_attempts):
        assert _verify(api, STUDENT, bad)[0] == 401
    # Locked: even the right code no longer works.
    assert _verify(api, STUDENT, good)[0] == 401


def test_code_expires(api: Api) -> None:
    _request(api, STUDENT)
    api.clock.advance(timedelta(minutes=api.settings.otp_minutes, seconds=1).total_seconds())
    assert _verify(api, STUDENT, api.mailer.sent[STUDENT])[0] == 401


def test_code_single_use(api: Api) -> None:
    _request(api, STUDENT)
    code = api.mailer.sent[STUDENT]
    assert _verify(api, STUDENT, code)[0] == 200
    assert _verify(api, STUDENT, code)[0] == 401


def test_new_code_replaces_old(api: Api) -> None:
    _request(api, STUDENT)
    first = api.mailer.sent[STUDENT]
    _request(api, STUDENT)
    if api.mailer.sent[STUDENT] != first:
        assert _verify(api, STUDENT, first)[0] == 401


def test_code_request_rate_limit(api: Api) -> None:
    for _ in range(api.settings.otp_max_per_15_minutes):
        assert _request(api, STUDENT) == 202
    assert _request(api, STUDENT) == 429
    api.clock.advance(16 * 60)
    assert _request(api, STUDENT) == 202


def test_access_token_expires(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    api.clock.advance(api.settings.access_token_minutes * 60 + 1)
    assert api.client.get("/auth/me", headers=headers).status_code == 401


def test_bad_tokens_refused(api: Api) -> None:
    assert api.client.get("/auth/me").status_code == 401
    assert api.client.get("/auth/me", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_refresh_rotates_and_detects_reuse(api: Api) -> None:
    api.client.post("/auth/request-code", json={"email": STUDENT})
    tokens = api.client.post(
        "/auth/verify-code",
        json={"email": STUDENT, "code": api.mailer.sent[STUDENT], "consent": True},
    ).json()
    first = tokens["refresh_token"]

    r = api.client.post("/auth/refresh", json={"refresh_token": first})
    assert r.status_code == 200
    second = r.json()["refresh_token"]
    assert second != first

    # The new token is used, then the old one comes back (stolen?): refused, and every
    # session is signed out.
    third = api.client.post("/auth/refresh", json={"refresh_token": second}).json()
    assert api.client.post("/auth/refresh", json={"refresh_token": first}).status_code == 401
    r = api.client.post("/auth/refresh", json={"refresh_token": third["refresh_token"]})
    assert r.status_code == 401


def _first_refresh_token(api: Api) -> str:
    api.client.post("/auth/request-code", json={"email": STUDENT})
    r = api.client.post(
        "/auth/verify-code",
        json={"email": STUDENT, "code": api.mailer.sent[STUDENT], "consent": True},
    )
    token: str = r.json()["refresh_token"]
    return token


def _refresh(api: Api, token: str) -> tuple[int, str | None]:
    r = api.client.post("/auth/refresh", json={"refresh_token": token})
    return r.status_code, r.json().get("refresh_token")


def test_lost_reply_old_token_works_within_a_minute(api: Api) -> None:
    first = _first_refresh_token(api)
    _, lost = _refresh(api, first)  # the phone never receives this reply
    api.clock.advance(30)
    code, second = _refresh(api, first)  # it retries with the token it still has
    assert code == 200 and second not in (None, lost)
    code, third = _refresh(api, first)  # and the reply is lost again: still fine
    assert code == 200 and third not in (None, second)
    # The tokens it never received are dead (and presenting one counts as theft).
    assert _refresh(api, lost or "")[0] == 401
    assert _refresh(api, third or "")[0] == 401  # theft response signed everything out


def test_lost_reply_grace_counts_from_the_first_swap(api: Api) -> None:
    first = _first_refresh_token(api)
    _refresh(api, first)
    api.clock.advance(40)
    assert _refresh(api, first)[0] == 200
    api.clock.advance(api.settings.refresh_reuse_grace_seconds - 40 + 1)
    assert _refresh(api, first)[0] == 401  # past the grace: theft


def test_no_grace_once_the_new_token_was_used(api: Api) -> None:
    first = _first_refresh_token(api)
    _, second = _refresh(api, first)
    code, third = _refresh(api, second or "")
    assert code == 200
    assert _refresh(api, first)[0] == 401  # the phone clearly had the new token: theft
    assert _refresh(api, third or "")[0] == 401  # everything signed out


def test_refresh_token_expires(api: Api) -> None:
    api.client.post("/auth/request-code", json={"email": STUDENT})
    tokens = api.client.post(
        "/auth/verify-code",
        json={"email": STUDENT, "code": api.mailer.sent[STUDENT], "consent": True},
    ).json()
    api.clock.advance(timedelta(days=api.settings.refresh_token_days, seconds=1).total_seconds())
    r = api.client.post("/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert r.status_code == 401


def test_email_provider_failure_is_503(api: Api) -> None:
    from attendanz.mailer import MailerError

    class Broken:
        def send_code(self, email: str, code: str) -> None:
            raise MailerError("down")

    api.client.app.state.mailer = Broken()  # type: ignore[attr-defined]
    r = api.client.post("/auth/request-code", json={"email": STUDENT})
    assert r.status_code == 503
    assert "try again" in r.json()["detail"]


# --- agreeing again when the consent text changes (ADR 0019) -------------------------------


def test_consent_is_current_after_signing_in(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    me = api.client.get("/auth/me", headers=headers).json()
    assert me["consent_current"] is True
    assert me["consent_policy_version"] == api.settings.consent_policy_version


def test_older_consent_is_not_current_until_given_again(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == STUDENT))
        assert user is not None
        user.consent_version = "2026-12-draft"
        db.commit()
    assert api.client.get("/auth/me", headers=headers).json()["consent_current"] is False

    version = api.settings.consent_policy_version
    api.clock.advance(60)
    r = api.client.post(
        "/auth/consent", json={"accept": True, "policy_version": version}, headers=headers
    )
    assert r.status_code == 200, r.text
    assert r.json()["consent_current"] is True
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == STUDENT))
        assert user is not None
        assert user.consent_version == version
        assert user.consent_at == api.clock.now()


def test_consent_refused_or_for_another_text_is_not_recorded(api: Api) -> None:
    headers = api.sign_in(STUDENT)
    with Session(api.engine) as db:
        user = db.scalar(select(User).where(User.email == STUDENT))
        assert user is not None
        user.consent_version = "2026-12-draft"
        db.commit()
    version = api.settings.consent_policy_version
    no = api.client.post(
        "/auth/consent", json={"accept": False, "policy_version": version}, headers=headers
    )
    stale = api.client.post(
        "/auth/consent", json={"accept": True, "policy_version": "old"}, headers=headers
    )
    assert (no.status_code, stale.status_code) == (400, 409)
    assert api.client.get("/auth/me", headers=headers).json()["consent_current"] is False


def test_consent_needs_sign_in(api: Api) -> None:
    r = api.client.post("/auth/consent", json={"accept": True, "policy_version": "x"})
    assert r.status_code == 401
