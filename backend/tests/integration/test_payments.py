"""Paying through Novac, and what the free months allow (ADR 0030). Novac is a stand-in."""

from datetime import timedelta

import pytest
from sqlalchemy import update
from sqlalchemy.orm import Session

from attendanz.crypto.token import window_at
from attendanz.models import User
from attendanz.novac import Checkout, NovacError, TransferAccount, UssdBank, Verified
from tests.integration.conftest import (
    ASSISTANT,
    REP,
    STUDENT,
    Api,
    Course,
    LiveSession,
    start_session,
)
from tests.phone import FakePhone

NOVAC_IP = "18.233.137.110"


class FakeNovac:
    domain = "test"

    def __init__(self) -> None:
        self.started: list[Checkout] = []
        self.answers: dict[str, Verified] = {}
        self.down = False
        self.verifications = 0

    def start(self, checkout: Checkout) -> str:
        if self.down:
            raise NovacError("down")
        self.started.append(checkout)
        self.answers[checkout.reference] = Verified(
            checkout.reference, "pending", checkout.amount, "NGN", "test"
        )
        return f"https://checkout.example.test/pay?reference={checkout.reference}"

    def bank_transfer(self, reference: str) -> TransferAccount:
        amount = self.answers[reference].amount
        return TransferAccount("Test Bank", "0123456789", "Test Student", amount, 20)

    def ussd_banks(self) -> list[UssdBank]:
        if self.down:
            raise NovacError("down")
        return [UssdBank("000", "Test Bank 1")]

    def ussd(self, reference: str, bank_code: str) -> str:
        if bank_code != "000":
            raise NovacError("unknown bank")
        return "*123*1#"

    def verify(self, reference: str) -> Verified:
        self.verifications += 1
        if self.down:
            raise NovacError("down")
        return self.answers[reference]

    def set(self, ref: str, status: str, **changes: object) -> None:
        old = self.answers[ref]
        fields = {
            "reference": old.reference,
            "status": status,
            "amount": old.amount,
            "currency": old.currency,
            "domain": old.domain,
            "channel": "card" if status == "successful" else "",
        }
        fields.update(changes)
        self.answers[ref] = Verified(**fields)  # type: ignore[arg-type]


@pytest.fixture
def novac(api: Api) -> FakeNovac:
    fake = FakeNovac()
    api.client.app.state.novac = fake  # type: ignore[attr-defined]
    return fake


def _end_trial(api: Api, email: str, at_days: float = 0) -> None:
    with Session(api.engine) as db:
        db.execute(
            update(User)
            .where(User.email == email)
            .values(trial_ends_at=api.clock.now() + timedelta(days=at_days))
        )
        db.commit()


def _plan(api: Api, headers: dict[str, str]) -> dict[str, object]:
    r = api.client.get("/me/plan", headers=headers)
    assert r.status_code == 200, r.text
    out: dict[str, object] = r.json()
    return out


def _pay(api: Api, headers: dict[str, str], plan: str = "half") -> str:
    r = api.client.post("/payments", json={"plan": plan}, headers=headers)
    assert r.status_code == 201, r.text
    ref: str = r.json()["reference"]
    assert r.json()["checkout_url"].startswith("https://")
    return ref


def _webhook(
    api: Api,
    reference: str,
    ip: str = NOVAC_IP,
    body_status: str = "successful",
    channel: str = "card",
) -> int:
    r = api.client.post(
        "/payments/webhook",
        json={
            "data": {"transactionReference": reference, "status": body_status, "channel": channel}
        },
        headers={"CF-Connecting-IP": ip},
    )
    return r.status_code


def _check_in(
    api: Api, session: LiveSession, headers: dict[str, str], phone: FakePhone
) -> dict[str, object]:
    [result] = api.checkin(
        headers, phone.checkin(session=session, window=window_at(api.clock.now()))
    )
    return result


def test_new_accounts_have_three_free_months_and_reps_never_pay(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    plan = _plan(api, student)
    assert plan["state"] == "trial"
    # Counted by the database from sign-up; the test clock is fixed in the past.
    assert plan["days_left"] >= 89  # type: ignore[operator]
    assert [p["amount"] for p in plan["plans"]] == [300, 500]  # type: ignore[attr-defined]
    assert plan["can_pay"] is True
    assert plan["test_mode"] is True  # the stand-in uses test payments
    for rep in (course.rep, course.assistant):
        assert _plan(api, rep)["state"] == "free"
        r = api.client.post("/payments", json={"plan": "half"}, headers=rep)
        assert r.status_code == 409


def test_after_the_free_months_only_paid_students_check_in(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(student, phone)
    _end_trial(api, STUDENT, at_days=-1)
    _end_trial(api, REP, at_days=-1)
    assert _plan(api, student)["state"] == "expired"
    session = start_session(api, course, course.assistant, "open")
    result = _check_in(api, session, student, phone)
    assert result["status"] == "rejected" and result["reason"] == "not_paid"

    ref = _pay(api, student)
    novac.set(ref, "successful")
    assert _webhook(api, ref) == 200
    plan = _plan(api, student)
    assert plan["state"] == "paid"
    assert plan["access_until"] is not None
    assert _check_in(api, session, student, phone)["status"] != "rejected"


def test_the_phone_and_the_webhook_body_are_never_believed(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    ref = _pay(api, student)
    # The notice says paid, Novac does not.
    assert _webhook(api, ref, body_status="successful") == 200
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "pending"
    # Not from Novac's address: refused before anything is asked.
    before = novac.verifications
    assert _webhook(api, ref, ip="203.0.113.50") == 403
    assert novac.verifications == before
    # Another student cannot look at it.
    other = api.sign_in(ASSISTANT)
    assert api.client.get(f"/payments/{ref}", headers=other).status_code == 404


@pytest.mark.parametrize(
    "changes",
    [{"amount": 100}, {"currency": "USD"}, {"domain": "live"}, {"reference": "SOMEONE-ELSES-REF"}],
)
def test_a_payment_that_does_not_match_gives_nothing(
    api: Api, course: Course, novac: FakeNovac, changes: dict[str, object]
) -> None:
    student = api.sign_in(STUDENT)
    trial = _plan(api, student)["access_until"]
    ref = _pay(api, student)
    novac.set(ref, "successful", **changes)
    _webhook(api, ref)
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "mismatch"
    assert _plan(api, student)["access_until"] == trial


def test_told_twice_counts_once_and_early_payment_adds_on(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    trial_end = _plan(api, student)["access_until"]
    ref = _pay(api, student, "year")
    novac.set(ref, "successful")
    for _ in range(3):
        _webhook(api, ref)
    api.client.get(f"/payments/{ref}", headers=student)
    r = api.client.get(f"/payments/return?reference={ref}")
    assert r.status_code == 200 and "Payment received" in r.text
    plan = _plan(api, student)
    from datetime import datetime

    added = datetime.fromisoformat(plan["access_until"]) - datetime.fromisoformat(trial_end)  # type: ignore[arg-type]
    assert added == timedelta(days=365)  # starts when the free months end, counted once
    assert [p["status"] for p in plan["payments"]] == ["successful"]  # type: ignore[attr-defined]


def test_a_missed_notice_is_caught_up_and_a_reversal_takes_it_back(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    _end_trial(api, STUDENT, at_days=-1)
    ref = _pay(api, student)
    novac.set(ref, "successful")  # paid, but Novac's notice never arrives
    assert _plan(api, student)["state"] == "expired"
    api.clock.advance(31 * 60)
    student = api.sign_in(STUDENT)
    assert _plan(api, student)["state"] == "paid"
    novac.set(ref, "reversed")
    assert _webhook(api, ref, channel="") == 200  # a paid one is asked about regardless
    assert _plan(api, student)["state"] == "expired"


def test_novac_is_not_asked_while_the_student_may_still_be_paying(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    """Asking too early breaks the payment in Novac's test mode."""
    student = api.sign_in(STUDENT)
    ref = _pay(api, student)
    _plan(api, student)
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "pending"
    assert _webhook(api, ref, channel="") == 200  # a notice showing nobody has paid
    assert _webhook(api, "ATZ-NOT-OURS") == 200
    assert novac.verifications == 0
    novac.set(ref, "successful")
    _webhook(api, ref)
    assert novac.verifications == 1
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "successful"


def test_novac_down_keeps_things_as_they_were(api: Api, course: Course, novac: FakeNovac) -> None:
    student = api.sign_in(STUDENT)
    ref = _pay(api, student)
    novac.down = True
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "pending"
    assert api.client.post("/payments", json={"plan": "half"}, headers=student).status_code == 502
    assert "still being confirmed" in api.client.get(f"/payments/return?reference={ref}").text


def test_without_novac_nobody_can_pay(api: Api, course: Course) -> None:
    student = api.sign_in(STUDENT)
    assert _plan(api, student)["can_pay"] is False
    assert _plan(api, student)["test_mode"] is False
    assert api.client.post("/payments", json={"plan": "half"}, headers=student).status_code == 503


def test_unknown_plans_and_too_many_attempts_are_refused(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    student = api.sign_in(STUDENT)
    assert (
        api.client.post("/payments", json={"plan": "forever"}, headers=student).status_code == 409
    )
    for _ in range(10):
        _pay(api, student)
    assert api.client.post("/payments", json={"plan": "half"}, headers=student).status_code == 409


def test_successful_with_no_way_of_paying_is_not_paid(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    """What Novac's test mode says about a payment nobody has made."""
    student = api.sign_in(STUDENT)
    _end_trial(api, STUDENT, at_days=-1)
    ref = _pay(api, student)
    novac.set(ref, "successful", channel="")
    api.client.get(f"/payments/return?reference={ref}")
    assert novac.verifications == 1
    assert _plan(api, student)["state"] == "expired"
    assert api.client.get(f"/payments/{ref}", headers=student).json()["status"] == "pending"
    novac.set(ref, "successful")  # now really paid, by card
    _webhook(api, ref)
    assert _plan(api, student)["state"] == "paid"


def test_i_have_paid_asks_novac_for_the_owner_only(
    api: Api, course: Course, novac: FakeNovac
) -> None:
    """Novac's test mode sends no notice until it has been asked, so the student can ask."""
    student = api.sign_in(STUDENT)
    _end_trial(api, STUDENT, at_days=-1)
    ref = _pay(api, student)
    assert _plan(api, student)["unfinished"] == ref
    other = api.sign_in(ASSISTANT)
    assert api.client.post(f"/payments/{ref}/check", headers=other).status_code == 404
    assert novac.verifications == 0
    r = api.client.post(f"/payments/{ref}/check", headers=student)
    assert r.json()["status"] == "pending"  # said so, but Novac has no payment yet
    novac.set(ref, "successful")
    r = api.client.post(f"/payments/{ref}/check", headers=student)
    assert r.json()["status"] == "successful"
    plan = _plan(api, student)
    assert plan["state"] == "paid" and plan["unfinished"] is None


def test_the_app_s_own_transfer_screen(api: Api, course: Course, novac: FakeNovac) -> None:
    student = api.sign_in(STUDENT)
    _end_trial(api, STUDENT, at_days=-1)
    r = api.client.post("/payments", json={"plan": "half", "method": "transfer"}, headers=student)
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["checkout_url"] is None and body["dial"] is None
    assert body["transfer"]["account_number"] == "0123456789"
    assert body["transfer"]["amount"] == 300
    # Having an account number is not having paid.
    assert _plan(api, student)["state"] == "expired"
    novac.set(body["reference"], "successful")
    r = api.client.post(f"/payments/{body['reference']}/check", headers=student)
    assert r.json()["status"] == "successful"
    assert _plan(api, student)["state"] == "paid"


def test_the_app_s_own_ussd_screen(api: Api, course: Course, novac: FakeNovac) -> None:
    student = api.sign_in(STUDENT)
    banks = api.client.get("/payments/ussd-banks", headers=student)
    assert banks.json() == [{"code": "000", "name": "Test Bank 1"}]
    assert api.client.get("/payments/ussd-banks").status_code == 401
    ask = {"plan": "year", "method": "ussd"}
    assert api.client.post("/payments", json=ask, headers=student).status_code == 409  # no bank
    r = api.client.post("/payments", json={**ask, "bank_code": "000"}, headers=student)
    assert r.json()["dial"] == "*123*1#"
    r = api.client.post("/payments", json={**ask, "bank_code": "999"}, headers=student)
    assert r.status_code == 502
    bad = {"plan": "year", "method": "cash"}
    assert api.client.post("/payments", json=bad, headers=student).status_code == 422


def test_the_logo_for_novac_s_page(api: Api) -> None:
    r = api.client.get("/payments/logo.png")
    assert r.status_code == 200 and r.content.startswith(b"\x89PNG")
