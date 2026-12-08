"""The attendance register and its CSV files."""

import csv
import io
from typing import Any

from attendanz.crypto.token import window_at
from attendanz.register import safe_cell
from tests.integration.conftest import STUDENT, STUDENT2, Api, Course, start_session
from tests.phone import FakePhone


def _rows(body: bytes) -> list[dict[str, str]]:
    text = body.decode("utf-8")
    assert text.startswith("\ufeff")
    return list(csv.DictReader(io.StringIO(text[1:])))


def _attend(api: Api, course: Course) -> tuple[Any, dict[str, str]]:
    session = start_session(api, course)
    headers = api.sign_in(STUDENT)
    phone = FakePhone()
    api.bind(headers, phone)
    api.checkin(headers, phone.checkin(session=session, window=window_at(api.clock.now())))
    return session, headers


def test_session_register_lists_present_and_absent(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register", headers=course.rep)
    assert r.status_code == 200, r.text
    states = {row["email"]: row["state"] for row in r.json()}
    assert states[STUDENT] == "present"
    assert states[STUDENT2] == "absent"
    assert len(states) == 4  # the whole class, rep and assistant included

    [held] = api.client.get(f"/courses/{course.id}/sessions", headers=course.rep).json()
    assert (held["present"], held["to_review"], held["not_accepted"]) == (1, 0, 0)


def test_csv_files(api: Api, course: Course) -> None:
    session, _ = _attend(api, course)
    r = api.client.get(f"/sessions/{session.id}/register.csv", headers=course.rep)
    assert r.headers["content-type"].startswith("text/csv")
    assert r.headers["content-disposition"].startswith('attachment; filename="CSC401-')
    by_email = {row["email"]: row for row in _rows(r.content)}
    assert by_email[STUDENT]["state"] == "present"
    assert by_email[STUDENT]["matric_no"] == "CSC/2021/045"
    assert by_email[STUDENT2]["checked_in_at"] == ""

    r = api.client.get(f"/courses/{course.id}/register.csv", headers=course.rep)
    assert 'filename="CSC401-attendance.csv"' in r.headers["content-disposition"]
    row = {x["email"]: x for x in _rows(r.content)}[STUDENT]
    assert (row["present"], row["sessions"]) == ("1", "1")
    assert row["2026-12-03 10:00"] == "present"  # Nigerian time


def test_a_name_cannot_become_a_formula(api: Api, course: Course) -> None:
    headers = api.sign_in(STUDENT)
    r = api.client.patch("/auth/me", json={"name": "=HYPERLINK(1)"}, headers=headers)
    assert r.status_code == 200, r.text
    r = api.client.get(f"/courses/{course.id}/register.csv", headers=course.rep)
    assert {x["email"]: x["name"] for x in _rows(r.content)}[STUDENT] == "'=HYPERLINK(1)"
    assert [safe_cell(v) for v in ("-1", "+1", "@a", "a=b")] == ["'-1", "'+1", "'@a", "a=b"]


def test_only_reps_and_assistants(api: Api, course: Course) -> None:
    session, headers = _attend(api, course)
    for url in (
        f"/sessions/{session.id}/register",
        f"/sessions/{session.id}/register.csv",
        f"/courses/{course.id}/register.csv",
        f"/courses/{course.id}/sessions",
    ):
        assert api.client.get(url, headers=headers).status_code == 403, url
