"""The admin screen's endpoints: who may ask, the password, the lockout and what comes back
(ADR 0035)."""

import json
from typing import Any

import pytest
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from attendanz import admin
from attendanz.metrics import Event, count_event
from attendanz.models import AdminAttempt
from tests.integration.conftest import REP, STUDENT, Api, LiveSession

PASSWORD = "a long made-up passphrase for tests"
# Hashing is slow on purpose, so it is done once for every test here.
HASH = admin.hash_password(PASSWORD)


@pytest.fixture
def owner(api: Api) -> dict[str, str]:
    """Sign-in headers of the one account on the admin list, with the screen switched on."""
    api.settings.admin_emails = [STUDENT]
    api.settings.admin_password_hash = type(api.settings.jwt_secret)(HASH)
    return api.sign_in(STUDENT)


def _unlock(api: Api, headers: dict[str, str], password: str = PASSWORD) -> Any:
    return api.client.post("/admin/unlock", json={"password": password}, headers=headers)


def _pass(api: Api, owner: dict[str, str]) -> dict[str, str]:
    r = _unlock(api, owner)
    assert r.status_code == 200, r.text
    return {**owner, "X-Admin-Pass": r.json()["token"]}


def _attempts(api: Api) -> int:
    with Session(api.engine) as db:
        return db.scalar(select(func.count()).select_from(AdminAttempt)) or 0


# --- who may ask --------------------------------------------------------------------------


def test_the_screen_is_not_found_unless_it_is_switched_on(api: Api) -> None:
    headers = api.sign_in(STUDENT)  # no list, no hash
    assert _unlock(api, headers).status_code == 404
    assert api.client.get("/admin/stats", headers=headers).status_code == 404


def test_an_account_not_on_the_list_finds_nothing_even_with_the_right_password(
    api: Api, owner: dict[str, str]
) -> None:
    other = api.sign_in(REP)
    assert _unlock(api, other).status_code == 404
    assert api.client.get("/admin/stats", headers=other).status_code == 404
    assert _attempts(api) == 0  # strangers leave no trace in the database


def test_the_list_without_a_password_hash_is_still_off(api: Api) -> None:
    api.settings.admin_emails = [STUDENT]
    assert _unlock(api, api.sign_in(STUDENT)).status_code == 404


def test_you_must_be_signed_in_first(api: Api, owner: dict[str, str]) -> None:
    assert api.client.post("/admin/unlock", json={"password": PASSWORD}).status_code == 401
    assert api.client.get("/admin/stats").status_code == 401


# --- the password, the pass and the lockout --------------------------------------------------


def test_a_wrong_password_is_refused_and_counted(api: Api, owner: dict[str, str]) -> None:
    r = _unlock(api, owner, "not it")
    assert r.status_code == 403 and "token" not in r.text
    assert _attempts(api) == 1


def test_the_right_password_gives_a_pass_that_opens_the_stats(
    api: Api, owner: dict[str, str]
) -> None:
    r = _unlock(api, owner)
    assert r.status_code == 200
    assert r.json()["expires_in"] == 15 * 60
    headers = {**owner, "X-Admin-Pass": r.json()["token"]}
    assert api.client.get("/admin/stats", headers=headers).status_code == 200


def test_stats_need_the_pass_and_a_sign_in_alone_is_not_enough(
    api: Api, owner: dict[str, str]
) -> None:
    r = api.client.get("/admin/stats", headers=owner)
    assert r.status_code == 403 and r.json()["detail"] == "admin_pass_required"
    r = api.client.get("/admin/stats", headers={**owner, "X-Admin-Pass": "junk"})
    assert r.status_code == 403


def test_the_sign_in_token_is_not_accepted_as_the_pass(api: Api, owner: dict[str, str]) -> None:
    token = owner["Authorization"].removeprefix("Bearer ")
    r = api.client.get("/admin/stats", headers={**owner, "X-Admin-Pass": token})
    assert r.status_code == 403


def test_the_pass_ends_after_its_minutes(api: Api, owner: dict[str, str]) -> None:
    headers = _pass(api, owner)
    api.clock.advance(14 * 60)
    # The sign-in itself lasts 15 minutes too, so the screen would need it renewed; the
    # pass is what is being tested, so sign in again and keep the old pass.
    fresh = api.sign_in(STUDENT)
    assert (
        api.client.get(
            "/admin/stats", headers={**fresh, "X-Admin-Pass": headers["X-Admin-Pass"]}
        ).status_code
        == 200
    )
    api.clock.advance(2 * 60)
    fresh = api.sign_in(STUDENT)
    r = api.client.get("/admin/stats", headers={**fresh, "X-Admin-Pass": headers["X-Admin-Pass"]})
    assert r.status_code == 403 and r.json()["detail"] == "admin_pass_required"


def test_another_accounts_pass_does_not_work(api: Api, owner: dict[str, str]) -> None:
    api.settings.admin_emails = [STUDENT, REP]
    mine = _pass(api, owner)
    theirs = api.sign_in(REP)
    r = api.client.get("/admin/stats", headers={**theirs, "X-Admin-Pass": mine["X-Admin-Pass"]})
    assert r.status_code == 403


def test_five_wrong_passwords_lock_the_account_even_for_the_right_one(
    api: Api, owner: dict[str, str]
) -> None:
    for _ in range(5):
        assert _unlock(api, owner, "wrong").status_code == 403
    r = _unlock(api, owner)  # the right password, but locked
    assert r.status_code == 429
    assert r.headers["Retry-After"] == str(30 * 60)
    assert _attempts(api) == 5  # a locked try is not counted again


def test_the_lock_ends_after_its_minutes(api: Api, owner: dict[str, str]) -> None:
    for _ in range(5):
        _unlock(api, owner, "wrong")
    api.clock.advance(31 * 60)
    headers = api.sign_in(STUDENT)
    assert _unlock(api, headers).status_code == 200


def test_a_right_password_forgives_the_earlier_wrong_ones(api: Api, owner: dict[str, str]) -> None:
    for _ in range(4):
        _unlock(api, owner, "wrong")
    assert _unlock(api, owner).status_code == 200
    assert _attempts(api) == 0
    for _ in range(4):  # a fresh allowance of tries
        assert _unlock(api, owner, "wrong").status_code == 403


def test_old_wrong_tries_are_deleted(api: Api, owner: dict[str, str]) -> None:
    _unlock(api, owner, "wrong")
    api.clock.advance(2 * 86400)
    headers = api.sign_in(STUDENT)
    _unlock(api, headers, "wrong again")
    assert _attempts(api) == 1


# --- what comes back ------------------------------------------------------------------------


def _stats(api: Api, headers: dict[str, str], **params: object) -> dict[str, Any]:
    r = api.client.get("/admin/stats", params=params, headers=headers)  # type: ignore[arg-type]
    assert r.status_code == 200, r.text
    body: dict[str, Any] = r.json()
    return body


def test_the_stats_carry_totals_checkins_timings_and_counters(
    api: Api, owner: dict[str, str], session: LiveSession
) -> None:
    with Session(api.engine) as db:
        count_event(db, Event.SELFIE_DELETED_REVIEWED, 2, now=api.clock.now())
        db.commit()
    headers = _pass(api, owner)
    api.client.app.state.timings.flush()  # type: ignore[attr-defined]
    body = _stats(api, headers, interval=30)

    assert body["day"] == "2026-12-03" and body["interval_minutes"] == 30
    totals = {row["label"]: row["value"] for row in body["overview"]}
    assert totals["users"] >= 3 and totals["sessions"] == 1 and totals["check-ins"] == 1
    # Midnight to the half hour that holds "now" (10:00 Nigerian time), no future buckets.
    assert len(body["checkins"]) == 21
    assert [b["total"] for b in body["checkins"]][-1] == 1
    assert sum(b["total"] for b in body["checkins"]) == 1
    routes = {r["route"] for r in body["routes"]}
    assert "POST /sessions" in routes and "POST /admin/unlock" in routes
    one = next(r for r in body["routes"] if r["route"] == "POST /sessions")
    assert one["count"] == 1 and one["avg_ms"] >= 0 and one["errors"] == 0
    assert body["timings"], "answer times over the day"
    deleted = body["counters"]["selfie_deleted_reviewed"]
    assert deleted == [{"day": "2026-12-03", "count": 2}]


def test_a_past_day_shows_all_its_buckets_and_the_interval_can_be_a_minute(
    api: Api, owner: dict[str, str], session: LiveSession
) -> None:
    headers = _pass(api, owner)
    body = _stats(api, headers, day="2026-12-02", interval=60)
    assert len(body["checkins"]) == 24 and sum(b["total"] for b in body["checkins"]) == 0
    body = _stats(api, headers, day="2026-12-03", interval=1)
    assert sum(b["total"] for b in body["checkins"]) == 1
    assert len(body["checkins"]) == 601  # midnight to 10:00 Nigerian time, a bucket a minute


def test_one_sessions_arrival_can_be_asked_for(
    api: Api, owner: dict[str, str], session: LiveSession
) -> None:
    body = _stats(api, _pass(api, owner), session=str(session.id), interval=5)
    assert sum(b["total"] for b in body["checkins"]) == 1
    assert (
        _stats(api, _pass(api, owner), session="00000000-0000-0000-0000-000000000000")["checkins"]
        == []
    )


@pytest.mark.parametrize("params", [{"interval": 0}, {"interval": 241}, {"day": "tomorrow"}])
def test_bad_asks_are_refused(api: Api, owner: dict[str, str], params: dict[str, object]) -> None:
    r = api.client.get("/admin/stats", params=params, headers=_pass(api, owner))  # type: ignore[arg-type]
    assert r.status_code == 422


def test_nothing_in_the_stats_names_a_person(
    api: Api, owner: dict[str, str], session: LiveSession
) -> None:
    api.sign_in(REP)
    text = json.dumps(_stats(api, _pass(api, owner)))
    for email in (STUDENT, REP):
        assert email not in text
    assert STUDENT.split("@")[0] not in text
